package com.mycompany.myapp.web.rest;

import com.mycompany.myapp.service.BlogImageService;
import com.mycompany.myapp.service.BlogImageService.UploadedBlogImage;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * Viết tay (2026-11-30): tải ảnh bài viết lên từ trang soạn bài. Nằm dưới /api/blog-posts nên dùng chung quyền với bài
 * viết (SecurityConfiguration: ghi cho ROLE_ADMIN và ROLE_POST_EDIT).
 */
@RestController
@RequestMapping("/api/blog-posts/images")
@Tag(name = "blog-images", description = "Ảnh bài viết tải lên từ máy tính")
public class BlogImageResource {

    private final BlogImageService service;

    public BlogImageResource(BlogImageService service) {
        this.service = service;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(
        summary = "Tải một ảnh lên",
        description = "Trường file: \"file\". JPEG, PNG, WebP, GIF, AVIF, tối đa 5 MB. Trả về url để gán làm ảnh đại diện."
    )
    public UploadedBlogImage upload(@RequestParam("file") MultipartFile file) {
        return service.upload(file);
    }
}
