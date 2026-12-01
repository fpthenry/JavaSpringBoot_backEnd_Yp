package com.mycompany.myapp.service;

import com.mycompany.myapp.repository.GalleryOrderRepository;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Viết tay (2026-12-01): thứ tự banner trong một vị trí, thay cho ô nhập số "Thứ tự".
 * <ul>
 *   <li>Banner mới luôn đứng đầu vị trí của nó (cả khi chuyển banner sang vị trí khác).</li>
 *   <li>Kéo thả trong trang quản lý banner gửi cả danh sách id theo thứ tự mới.</li>
 * </ul>
 * Mỗi lần đổi, cả vị trí được đánh số lại 1, 2, 3… (dữ liệu cũ từ WordPress có nhiều banner trùng số).
 */
@Service
@Transactional
public class GalleryOrderService {

    private final GalleryOrderRepository repository;

    public GalleryOrderService(GalleryOrderRepository repository) {
        this.repository = repository;
    }

    @Transactional(readOnly = true)
    public Optional<Long> galleryOf(Long imageId) {
        return repository.findGalleryId(imageId);
    }

    @Transactional(readOnly = true)
    public Optional<Integer> displayOrderOf(Long imageId) {
        return repository.findDisplayOrder(imageId);
    }

    /** Đưa banner lên đầu vị trí của nó; các banner khác giữ nguyên thứ tự, lùi xuống một bậc. */
    public void placeFirst(Long imageId) {
        repository.findGalleryId(imageId).ifPresent(galleryId -> {
            List<Long> ids = new ArrayList<>(repository.findIdsInOrder(galleryId));
            ids.remove(imageId);
            ids.addFirst(imageId);
            renumber(ids);
        });
    }

    /**
     * Xếp lại các banner của một vị trí theo đúng danh sách gửi lên.
     *
     * @throws ResponseStatusException 409 nếu danh sách không khớp các banner hiện có của vị trí (trang quản trị đang
     *     hiện dữ liệu cũ: người khác vừa thêm/xóa banner), để tải lại rồi kéo lại, không xếp sai.
     */
    public void reorder(Long galleryId, List<Long> imageIds) {
        List<Long> current = repository.findIdsInOrder(galleryId);
        if (imageIds == null || imageIds.size() != current.size() || !new HashSet<>(imageIds).equals(new HashSet<>(current))) {
            throw new ResponseStatusException(
                HttpStatus.CONFLICT,
                "Danh sách banner của vị trí đã thay đổi, hãy tải lại trang rồi kéo thả lại"
            );
        }
        renumber(imageIds);
    }

    private void renumber(List<Long> ids) {
        for (int i = 0; i < ids.size(); i++) {
            repository.setDisplayOrder(ids.get(i), i + 1);
        }
    }
}
