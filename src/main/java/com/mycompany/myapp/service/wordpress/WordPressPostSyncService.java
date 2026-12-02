package com.mycompany.myapp.service.wordpress;

import com.mycompany.myapp.domain.BlogCategory;
import com.mycompany.myapp.domain.BlogPost;
import com.mycompany.myapp.domain.Tag;
import com.mycompany.myapp.service.ElasticsearchReindexService;
import jakarta.annotation.PreDestroy;
import jakarta.persistence.EntityManager;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.util.HtmlUtils;
import tools.jackson.databind.JsonNode;

/**
 * Đồng bộ bài viết, danh mục và thẻ từ WordPress (REST API công khai) sang BlogPost, BlogCategory, Tag.
 * <ul>
 *   <li>Theo id WordPress ({@code wpId}, {@code wpTermId}); <b>không xóa gì</b>, chạy lại nhiều lần được.</li>
 *   <li>Sửa tay (2026-12-02), an toàn khi đã sửa dữ liệu trên hệ thống mới:
 *     <ul>
 *       <li>Danh mục, thẻ: chỉ <b>thêm mới</b>; cái đã có giữ nguyên (tên, đường dẫn, mô tả, danh mục cha sửa ở hệ thống mới
 *       không bị đè). Danh mục/thẻ tạo trên hệ thống mới (chưa có id WordPress) trùng đường dẫn thì nối vào, không tạo trùng.</li>
 *       <li>Bài viết: bài mới thì thêm; bài đã có chỉ cập nhật khi WordPress sửa <b>sau</b> lần sửa cuối ở hệ thống mới
 *       ({@link #decide}); hệ thống mới sửa sau thì giữ nguyên. Từ khóa SEO và lượt xem không bao giờ bị đổi.</li>
 *     </ul>
 *   </li>
 *   <li>Thứ tự: danh mục → thẻ → bài viết (mỗi trang 100 bài một transaction) → reindex Elasticsearch (chỉ khi có thay đổi).</li>
 *   <li>Chỉ đọc được bài đã xuất bản (bài nháp cần đăng nhập WordPress).</li>
 *   <li>Chạy nền trên một luồng riêng, chỉ một job tại một thời điểm. Trang quản trị: Đồng bộ WordPress.</li>
 * </ul>
 */
@Service
public class WordPressPostSyncService {

    private static final Logger LOG = LoggerFactory.getLogger(WordPressPostSyncService.class);

    /** Số dòng tối đa trong danh sách bài thay đổi gửi về trang quản trị. */
    static final int MAX_CHANGES = 500;

    /** Việc làm với một bài WordPress. */
    public enum PostAction {
        /** Chưa có ở hệ thống mới: thêm. */
        CREATED,
        /** WordPress sửa sau hệ thống mới: cập nhật theo WordPress. */
        UPDATED,
        /** Không ai sửa từ lần đồng bộ trước: bỏ qua. */
        UNCHANGED,
        /** Hệ thống mới sửa sau WordPress: giữ bản của hệ thống mới. */
        KEPT_LOCAL,
    }

    private final WordPressClient client;
    private final EntityManager entityManager;
    private final TransactionTemplate transaction;
    private final ElasticsearchReindexService reindexService;

    private final ExecutorService executor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "wordpress-sync");
        thread.setDaemon(true);
        return thread;
    });
    private final AtomicBoolean running = new AtomicBoolean(false);
    private volatile Progress progress = new Progress("IDLE");

    public WordPressPostSyncService(
        WordPressClient client,
        EntityManager entityManager,
        PlatformTransactionManager transactionManager,
        ElasticsearchReindexService reindexService
    ) {
        this.client = client;
        this.entityManager = entityManager;
        this.transaction = new TransactionTemplate(transactionManager);
        this.reindexService = reindexService;
    }

    /** Bắt đầu đồng bộ ở chế độ nền. @throws IllegalStateException nếu đang có job chạy. */
    public SyncStatus start() {
        if (!running.compareAndSet(false, true)) {
            throw new IllegalStateException("Đang có job đồng bộ WordPress chạy");
        }
        progress = new Progress("RUNNING");
        executor.submit(this::run);
        return getStatus();
    }

    public SyncStatus getStatus() {
        return progress.snapshot();
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }

    private void run() {
        Progress p = progress;
        try {
            syncCategories(p);
            syncTags(p);
            syncPosts(p);
            if (p.hasChanges()) {
                p.phase("reindex");
                startReindex();
            }
            p.finish(null);
            LOG.info("Đồng bộ WordPress xong: {}", p.snapshot());
        } catch (Exception e) {
            LOG.error("Đồng bộ WordPress lỗi", e);
            p.finish(e.getClass().getSimpleName() + ": " + e.getMessage());
        } finally {
            running.set(false);
        }
    }

    // ---------------------------------------------------------------- danh mục

    void syncCategories(Progress p) {
        p.phase("categories");
        Map<Long, Long> parentOfCreated = new HashMap<>();
        client.forEachPage("/wp/v2/categories", null, page ->
            transaction.executeWithoutResult(tx -> {
                Map<Long, BlogCategory> existing = findByWpIds(BlogCategory.class, "wpTermId", wpIds(page.items()));
                for (JsonNode node : page.items()) {
                    long wpId = node.path("id").asLong();
                    if (existing.containsKey(wpId)) {
                        p.categoriesExisting++;
                        continue;
                    }
                    String slug = truncate(decodeSlug(text(node, "slug")), 255);
                    BlogCategory local = findLocalOnlyBySlug(BlogCategory.class, "wpTermId", slug);
                    if (local != null) {
                        // Tạo trên hệ thống mới trước, cùng đường dẫn: nối id WordPress, giữ nguyên nội dung
                        local.setWpTermId(wpId);
                        p.categoriesExisting++;
                        continue;
                    }
                    BlogCategory category = new BlogCategory();
                    category.setWpTermId(wpId);
                    category.setName(truncate(unescape(text(node, "name")), 255));
                    category.setSlug(slug);
                    category.setDescription(text(node, "description"));
                    category.setPostCount(node.path("count").asInt());
                    entityManager.persist(category);
                    p.categoriesCreated++;
                    long parent = node.path("parent").asLong();
                    if (parent != 0) {
                        parentOfCreated.put(wpId, parent);
                    }
                }
                entityManager.flush();
                entityManager.clear();
            })
        );
        // Lượt 2: gán cha cho danh mục vừa tạo (cha có thể nằm ở trang sau)
        if (!parentOfCreated.isEmpty()) {
            transaction.executeWithoutResult(tx -> {
                Set<Long> ids = new HashSet<>(parentOfCreated.keySet());
                ids.addAll(parentOfCreated.values());
                Map<Long, BlogCategory> all = findByWpIds(BlogCategory.class, "wpTermId", ids);
                parentOfCreated.forEach((wpId, parentWpId) -> all.get(wpId).setParent(all.get(parentWpId)));
            });
        }
    }

    // ---------------------------------------------------------------- thẻ

    void syncTags(Progress p) {
        p.phase("tags");
        client.forEachPage("/wp/v2/tags", null, page ->
            transaction.executeWithoutResult(tx -> {
                Map<Long, Tag> existing = findByWpIds(Tag.class, "wpTermId", wpIds(page.items()));
                for (JsonNode node : page.items()) {
                    long wpId = node.path("id").asLong();
                    if (existing.containsKey(wpId)) {
                        p.tagsExisting++;
                        continue;
                    }
                    String slug = truncate(decodeSlug(text(node, "slug")), 255);
                    Tag local = findLocalOnlyBySlug(Tag.class, "wpTermId", slug);
                    if (local != null) {
                        local.setWpTermId(wpId);
                        p.tagsExisting++;
                        continue;
                    }
                    Tag tag = new Tag();
                    tag.setWpTermId(wpId);
                    tag.setName(truncate(unescape(text(node, "name")), 255));
                    tag.setSlug(slug);
                    entityManager.persist(tag);
                    p.tagsCreated++;
                }
                entityManager.flush();
                entityManager.clear();
            })
        );
    }

    // ---------------------------------------------------------------- bài viết

    void syncPosts(Progress p) {
        p.phase("posts");
        Set<Long> seenWpIds = new HashSet<>();
        client.forEachPage("/wp/v2/posts", "_embed=author,wp:featuredmedia", page -> {
            transaction.executeWithoutResult(tx -> {
                List<Long> ids = wpIds(page.items());
                seenWpIds.addAll(ids);
                Map<Long, BlogPost> existing = findByWpIds(BlogPost.class, "wpId", ids);
                Map<Long, BlogCategory> categories = findByWpIds(BlogCategory.class, "wpTermId", termIds(page.items(), "categories"));
                Map<Long, Tag> tags = findByWpIds(Tag.class, "wpTermId", termIds(page.items(), "tags"));
                for (JsonNode node : page.items()) {
                    long wpId = node.path("id").asLong();
                    BlogPost post = existing.get(wpId);
                    if (post == null) {
                        // Bài soạn trên hệ thống mới (chưa có id WordPress) trùng đường dẫn: coi là cùng một bài
                        post = findLocalOnlyBySlug(BlogPost.class, "wpId", truncate(decodeSlug(text(node, "slug")), 500));
                        if (post != null) {
                            post.setWpId(wpId);
                        }
                    }
                    Instant wpModified = parseGmt(text(node, "modified_gmt"));
                    Instant localUpdated = post == null ? null : post.getUpdatedAt();
                    PostAction action = decide(post, wpModified);
                    if (action == PostAction.CREATED) {
                        post = new BlogPost();
                        post.setWpId(wpId);
                        post.setViewCount(0);
                    }
                    if (action == PostAction.CREATED || action == PostAction.UPDATED) {
                        applyPost(node, post, action == PostAction.CREATED);
                        post.setCategories(pick(node.path("categories"), categories));
                        post.setTags(pick(node.path("tags"), tags));
                    }
                    if (action == PostAction.CREATED) {
                        entityManager.persist(post);
                        entityManager.flush();
                    }
                    p.post(action, new PostChange(wpId, post.getId(), post.getTitle(), action, wpModified, localUpdated));
                }
                entityManager.flush();
                entityManager.clear();
            });
            p.postsTotalInWordPress = page.total();
        });
        long localOnly = transaction.execute(tx ->
            entityManager
                .createQuery("select count(p) from BlogPost p where p.wpId is null or p.wpId not in :seen", Long.class)
                .setParameter("seen", seenWpIds.isEmpty() ? Set.of(-1L) : seenWpIds)
                .getSingleResult()
        );
        p.postsOnlyInProject = localOnly;
    }

    /**
     * Thêm, cập nhật hay giữ nguyên một bài: so lần sửa cuối trên WordPress ({@code modified_gmt}) với {@code updatedAt}
     * ở hệ thống mới. Lần đồng bộ trước ghi {@code updatedAt} = ngày sửa trên WordPress, còn trang soạn bài ghi giờ lưu.
     */
    static PostAction decide(BlogPost existing, Instant wordPressModified) {
        if (existing == null) {
            return PostAction.CREATED;
        }
        Instant local = existing.getUpdatedAt();
        if (local == null) {
            return PostAction.UPDATED;
        }
        if (wordPressModified == null) {
            return PostAction.UNCHANGED;
        }
        // So đến giây: WordPress chỉ lưu đến giây
        int cmp = wordPressModified.truncatedTo(ChronoUnit.SECONDS).compareTo(local.truncatedTo(ChronoUnit.SECONDS));
        if (cmp > 0) {
            return PostAction.UPDATED;
        }
        return cmp == 0 ? PostAction.UNCHANGED : PostAction.KEPT_LOCAL;
    }

    private static void applyPost(JsonNode node, BlogPost post, boolean isNew) {
        String title = unescape(text(node.path("title"), "rendered"));
        post.setTitle(truncate(title == null || title.isBlank() ? "(không tiêu đề)" : title, 500));
        post.setSlug(truncate(decodeSlug(text(node, "slug")), 500));
        post.setContent(text(node.path("content"), "rendered"));
        post.setExcerpt(text(node.path("excerpt"), "rendered"));
        post.setStatus(truncate(text(node, "status"), 50));
        Instant published = parseGmt(text(node, "date_gmt"));
        post.setPublishedAt(published);
        post.setUpdatedAt(parseGmt(text(node, "modified_gmt")));
        if (isNew || post.getCreatedAt() == null) {
            post.setCreatedAt(published);
        }
        JsonNode embedded = node.path("_embedded");
        String thumbnail = text(embedded.path("wp:featuredmedia").path(0), "source_url");
        post.setThumbnail(thumbnail != null && thumbnail.length() <= 500 ? thumbnail : null);
        post.setAuthorName(truncate(unescape(text(embedded.path("author").path(0), "name")), 255));
    }

    // ---------------------------------------------------------------- tiện ích

    private void startReindex() {
        try {
            reindexService.start(List.of("blogcategory", "tag", "blogpost"));
        } catch (IllegalStateException e) {
            LOG.warn(
                "Không reindex được vì đang có job reindex khác; chạy lại sau: POST /api/admin/elasticsearch/reindex?entities=blogcategory,tag,blogpost"
            );
        }
    }

    private <T> Map<Long, T> findByWpIds(Class<T> type, String wpIdField, java.util.Collection<Long> wpIds) {
        if (wpIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, T> result = new HashMap<>();
        for (List<Long> chunk : chunks(List.copyOf(wpIds), 1000)) {
            List<Object[]> rows = entityManager
                .createQuery(
                    "select e." + wpIdField + ", e from " + type.getSimpleName() + " e where e." + wpIdField + " in :ids",
                    Object[].class
                )
                .setParameter("ids", chunk)
                .getResultList();
            rows.forEach(row -> result.put((Long) row[0], type.cast(row[1])));
        }
        return result;
    }

    /** Bản ghi tạo trên hệ thống mới (chưa có id WordPress) có đúng đường dẫn này; không có → null. */
    private <T> T findLocalOnlyBySlug(Class<T> type, String wpIdField, String slug) {
        if (slug == null || slug.isBlank()) {
            return null;
        }
        return entityManager
            .createQuery("select e from " + type.getSimpleName() + " e where e." + wpIdField + " is null and e.slug = :slug", type)
            .setParameter("slug", slug)
            .setMaxResults(1)
            .getResultStream()
            .findFirst()
            .orElse(null);
    }

    private static <T> List<List<T>> chunks(List<T> list, int size) {
        List<List<T>> result = new java.util.ArrayList<>();
        for (int i = 0; i < list.size(); i += size) {
            result.add(list.subList(i, Math.min(list.size(), i + size)));
        }
        return result;
    }

    private static List<Long> wpIds(List<JsonNode> items) {
        return items
            .stream()
            .map(node -> node.path("id").asLong())
            .toList();
    }

    private static Set<Long> termIds(List<JsonNode> items, String field) {
        Set<Long> ids = new HashSet<>();
        items.forEach(node -> node.path(field).forEach(id -> ids.add(id.asLong())));
        return ids;
    }

    private static <T> Set<T> pick(JsonNode wpIds, Map<Long, T> byWpId) {
        Set<T> result = new HashSet<>();
        wpIds.forEach(id -> {
            T value = byWpId.get(id.asLong());
            if (value != null) {
                result.add(value);
            }
        });
        return result;
    }

    static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isMissingNode() || value.isNull() ? null : value.asString();
    }

    static String unescape(String html) {
        return html == null ? null : HtmlUtils.htmlUnescape(html).trim();
    }

    /** Slug WordPress có thể bị mã hóa %xx (slug có ký tự Unicode). */
    static String decodeSlug(String slug) {
        if (slug == null) {
            return null;
        }
        try {
            return URLDecoder.decode(slug, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return slug;
        }
    }

    static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }

    /** date_gmt của WordPress không có múi giờ, ví dụ 2026-10-05T07:09:50 (là giờ UTC). */
    static Instant parseGmt(String value) {
        return value == null || value.isBlank() || value.startsWith("0000") ? null : Instant.parse(value + "Z");
    }

    /** Một bài được thêm, cập nhật hoặc giữ bản hệ thống mới (bài không đổi không liệt kê). */
    public record PostChange(Long wpId, Long id, String title, PostAction action, Instant wordPressModified, Instant localUpdated) {}

    /** Trạng thái job gửi về trang quản trị. */
    public record SyncStatus(
        String state,
        String phase,
        int categoriesCreated,
        int categoriesExisting,
        int tagsCreated,
        int tagsExisting,
        int postsCreated,
        int postsUpdated,
        int postsUnchanged,
        int postsKeptLocal,
        int postsTotalInWordPress,
        long postsOnlyInProject,
        List<PostChange> changes,
        boolean changesTruncated,
        Instant startedAt,
        Instant finishedAt,
        String error
    ) {}

    /** Tiến độ của một lần chạy: luồng đồng bộ ghi, trang quản trị đọc qua {@link #snapshot()}. */
    static final class Progress {

        private String state;
        private volatile String phase;
        volatile int categoriesCreated;
        volatile int categoriesExisting;
        volatile int tagsCreated;
        volatile int tagsExisting;
        volatile int postsTotalInWordPress;
        volatile long postsOnlyInProject;
        private final Map<PostAction, Integer> postCounts = new EnumMap<>(PostAction.class);
        private final List<PostChange> changes = new ArrayList<>();
        private boolean changesTruncated;
        private final Instant startedAt;
        private Instant finishedAt;
        private String error;

        Progress(String state) {
            this.state = state;
            this.startedAt = "IDLE".equals(state) ? null : Instant.now();
        }

        void phase(String phase) {
            this.phase = phase;
        }

        synchronized void post(PostAction action, PostChange change) {
            postCounts.merge(action, 1, Integer::sum);
            if (action == PostAction.UNCHANGED) {
                return;
            }
            if (changes.size() < MAX_CHANGES) {
                changes.add(change);
            } else {
                changesTruncated = true;
            }
        }

        synchronized int posts(PostAction action) {
            return postCounts.getOrDefault(action, 0);
        }

        boolean hasChanges() {
            return categoriesCreated + tagsCreated + posts(PostAction.CREATED) + posts(PostAction.UPDATED) > 0;
        }

        synchronized void finish(String failure) {
            state = failure == null ? "DONE" : "FAILED";
            if (failure == null) {
                phase = "done";
            }
            error = failure;
            finishedAt = Instant.now();
        }

        synchronized SyncStatus snapshot() {
            return new SyncStatus(
                state,
                phase,
                categoriesCreated,
                categoriesExisting,
                tagsCreated,
                tagsExisting,
                posts(PostAction.CREATED),
                posts(PostAction.UPDATED),
                posts(PostAction.UNCHANGED),
                posts(PostAction.KEPT_LOCAL),
                postsTotalInWordPress,
                postsOnlyInProject,
                List.copyOf(changes),
                changesTruncated,
                startedAt,
                finishedAt,
                error
            );
        }
    }
}
