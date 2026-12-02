package com.mycompany.myapp.service.wordpress;

import static org.assertj.core.api.Assertions.assertThat;

import com.mycompany.myapp.domain.BlogPost;
import com.mycompany.myapp.service.wordpress.WordPressPostSyncService.PostAction;
import com.mycompany.myapp.service.wordpress.WordPressPostSyncService.PostChange;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class WordPressPostSyncServiceTest {

    @Test
    void parsesWordPressGmtDates() {
        assertThat(WordPressPostSyncService.parseGmt("2026-10-05T07:09:50")).isEqualTo(Instant.parse("2026-10-05T07:09:50Z"));
        assertThat(WordPressPostSyncService.parseGmt("0000-00-00T00:00:00")).isNull();
        assertThat(WordPressPostSyncService.parseGmt(null)).isNull();
    }

    @Test
    void decodesHtmlEntitiesInTitles() {
        assertThat(WordPressPostSyncService.unescape("&#8220;Nh&agrave; M&aacute;y&#8221; &amp; Chuy&#7871;n")).isEqualTo(
            "“Nhà Máy” & Chuyến"
        );
    }

    @Test
    void decodesPercentEncodedSlugs() {
        assertThat(WordPressPostSyncService.decodeSlug("ha-n%e1%bb%99i")).isEqualTo("ha-nội");
        assertThat(WordPressPostSyncService.decodeSlug("cong-doan-vnpt")).isEqualTo("cong-doan-vnpt");
        assertThat(WordPressPostSyncService.decodeSlug("bad%zz")).isEqualTo("bad%zz");
    }

    @Test
    void truncatesLongValues() {
        assertThat(WordPressPostSyncService.truncate("abcdef", 3)).isEqualTo("abc");
        assertThat(WordPressPostSyncService.truncate("ab", 3)).isEqualTo("ab");
        assertThat(WordPressPostSyncService.truncate(null, 3)).isNull();
    }

    @Test
    void readsTextFieldsSafely() {
        JsonNode node = JsonMapper.builder().build().readTree("{\"a\":\"x\",\"b\":null,\"title\":{\"rendered\":\"T\"}}");
        assertThat(WordPressPostSyncService.text(node, "a")).isEqualTo("x");
        assertThat(WordPressPostSyncService.text(node, "b")).isNull();
        assertThat(WordPressPostSyncService.text(node, "missing")).isNull();
        assertThat(WordPressPostSyncService.text(node.path("title"), "rendered")).isEqualTo("T");
    }

    // Sửa tay (2026-12-02): bài đã có chỉ cập nhật khi WordPress sửa sau hệ thống mới

    private static BlogPost postUpdatedAt(String iso) {
        BlogPost post = new BlogPost();
        post.setUpdatedAt(iso == null ? null : Instant.parse(iso));
        return post;
    }

    @Test
    void newPostIsCreated() {
        assertThat(WordPressPostSyncService.decide(null, Instant.parse("2026-11-30T07:10:17Z"))).isEqualTo(PostAction.CREATED);
    }

    @Test
    void wordPressEditedLaterUpdatesThePost() {
        assertThat(WordPressPostSyncService.decide(postUpdatedAt("2026-10-05T06:39:45Z"), Instant.parse("2026-11-30T07:10:17Z"))).isEqualTo(
            PostAction.UPDATED
        );
    }

    @Test
    void sameModifiedTimeIsUnchanged() {
        // Lần đồng bộ trước ghi updatedAt = modified_gmt; hệ thống mới lưu đến phần nghìn giây, WordPress đến giây
        assertThat(
            WordPressPostSyncService.decide(postUpdatedAt("2026-10-05T06:39:45.000Z"), Instant.parse("2026-10-05T06:39:45Z"))
        ).isEqualTo(PostAction.UNCHANGED);
    }

    @Test
    void editedOnNewSystemLaterIsKept() {
        // Sửa trên trang soạn bài (updatedAt = giờ lưu) sau lần sửa cuối trên WordPress: không đè
        assertThat(
            WordPressPostSyncService.decide(postUpdatedAt("2026-12-01T03:00:00.123Z"), Instant.parse("2026-11-30T07:10:17Z"))
        ).isEqualTo(PostAction.KEPT_LOCAL);
    }

    @Test
    void postWithoutUpdateTimeTakesWordPress() {
        assertThat(WordPressPostSyncService.decide(postUpdatedAt(null), Instant.parse("2026-11-30T07:10:17Z"))).isEqualTo(
            PostAction.UPDATED
        );
    }

    @Test
    void progressCountsAndListsOnlyRealChanges() {
        var progress = new WordPressPostSyncService.Progress("RUNNING");
        progress.post(PostAction.CREATED, new PostChange(1L, 10L, "Mới", PostAction.CREATED, null, null));
        progress.post(PostAction.UNCHANGED, new PostChange(2L, 11L, "Cũ", PostAction.UNCHANGED, null, null));
        progress.post(PostAction.KEPT_LOCAL, new PostChange(3L, 12L, "Sửa ở hệ thống mới", PostAction.KEPT_LOCAL, null, null));
        assertThat(progress.hasChanges()).isTrue();
        progress.finish(null);
        var status = progress.snapshot();
        assertThat(status.state()).isEqualTo("DONE");
        assertThat(status.postsCreated()).isEqualTo(1);
        assertThat(status.postsUnchanged()).isEqualTo(1);
        assertThat(status.postsKeptLocal()).isEqualTo(1);
        assertThat(status.changes()).extracting(PostChange::wpId).containsExactly(1L, 3L);
    }

    @Test
    void nothingNewMeansNoReindex() {
        var progress = new WordPressPostSyncService.Progress("RUNNING");
        progress.post(PostAction.UNCHANGED, new PostChange(2L, 11L, "Cũ", PostAction.UNCHANGED, null, null));
        progress.post(PostAction.KEPT_LOCAL, new PostChange(3L, 12L, "x", PostAction.KEPT_LOCAL, null, null));
        assertThat(progress.hasChanges()).isFalse();
    }
}
