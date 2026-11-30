package com.mycompany.myapp.web.rest.publicapi;

import com.mycompany.myapp.service.BlogImageService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Duration;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Viết tay (2026-11-30): file ảnh bài viết đã tải lên. Không cần X-API-Key (PublicApiSecurityConfiguration: media/**),
 * để thẻ img và next/image tải trực tiếp. FE đi qua proxy cùng tên miền: /api/v1/media/blog-images/{id}/{fileName}.
 */
@RestController
@RequestMapping("/api/public/v1/media/blog-images")
@Tag(name = "public-blog-images", description = "API công khai: file ảnh bài viết đã tải lên (không cần X-API-Key)")
public class PublicBlogImageResource {

    /** Ảnh không bao giờ đổi nội dung (tải ảnh mới thì có id mới), nên trình duyệt/CDN giữ lâu được. */
    private static final CacheControl IMAGE_CACHE = CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable();

    private final BlogImageService service;

    public PublicBlogImageResource(BlogImageService service) {
        this.service = service;
    }

    @GetMapping({ "/{id}", "/{id}/{fileName}" })
    @Operation(summary = "File ảnh bài viết", description = "Tên file sau id chỉ để URL dễ đọc (Google Ảnh); ảnh tìm theo id.")
    public ResponseEntity<byte[]> get(@PathVariable("id") Long id) {
        return service
            .find(id)
            .map(image ->
                ResponseEntity.ok()
                    // Kiểu đã đọc từ nội dung file lúc tải lên, chỉ có thể là ảnh raster (BlogImageService.detectType).
                    // nosniff + CSP sandbox như ảnh banner: không trình duyệt nào chạy được script từ file này.
                    .contentType(MediaType.parseMediaType(image.getContentType()))
                    .cacheControl(IMAGE_CACHE)
                    .header("X-Content-Type-Options", "nosniff")
                    .header("Content-Security-Policy", "default-src 'none'; sandbox")
                    .body(image.getData())
            )
            .orElseGet(() -> ResponseEntity.notFound().build());
    }
}
