package com.mycompany.myapp.repository;

import com.mycompany.myapp.domain.GalleryImage;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * Viết tay (2026-12-01): thứ tự banner trong một vị trí. Chỉ đọc/ghi id, vị trí, thứ tự: không tải ảnh nhị phân.
 */
public interface GalleryOrderRepository extends Repository<GalleryImage, Long> {
    /** Id các banner của một vị trí theo thứ tự đang hiện. */
    @Query("select i.id from GalleryImage i where i.gallery.id = :galleryId order by i.displayOrder, i.id")
    List<Long> findIdsInOrder(@Param("galleryId") Long galleryId);

    @Query("select i.gallery.id from GalleryImage i where i.id = :id")
    Optional<Long> findGalleryId(@Param("id") Long id);

    @Query("select i.displayOrder from GalleryImage i where i.id = :id")
    Optional<Integer> findDisplayOrder(@Param("id") Long id);

    /** Ghi thẳng xuống DB: đẩy thay đổi đang chờ trước, xóa bộ nhớ đệm sau để lần đọc kế tiếp thấy số mới. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update GalleryImage i set i.displayOrder = :order where i.id = :id")
    int setDisplayOrder(@Param("id") Long id, @Param("order") int order);
}
