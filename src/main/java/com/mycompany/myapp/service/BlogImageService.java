package com.mycompany.myapp.service;

import com.mycompany.myapp.domain.BlogImage;
import com.mycompany.myapp.repository.BlogImageRepository;
import com.mycompany.myapp.security.SecurityUtils;
import com.mycompany.myapp.service.dvhc.AdministrativeUnits;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

/**
 * Viết tay (2026-11-30): tải ảnh bài viết lên (ảnh đại diện chọn từ máy tính trong trang soạn bài).
 * <ul>
 *   <li>Kiểu ảnh đọc từ nội dung file (chữ ký đầu file), không tin tên đuôi hay kiểu trình duyệt gửi: file HTML/SVG đổi
 *   đuôi thành .jpg bị từ chối, nên không chèn được mã độc qua "ảnh" (xem UploadedImageTypes).</li>
 *   <li>Tên file trong URL bỏ dấu, không dấu cách ("Bạc đạn 1.JPG" → "bac-dan-1.jpg"): next/image trên Linux không đọc
 *   được tên tiếng Việt có dấu cách, và tên có nghĩa giúp Google Ảnh.</li>
 * </ul>
 */
@Service
public class BlogImageService {

    /** URL công khai, tương đối với địa chỉ backend; FE đổi thành /api/v1/media/... (proxy cùng tên miền). */
    public static final String PUBLIC_PATH = "/api/public/v1/media/blog-images/";

    /** Ảnh bài viết lớn hơn mức này làm trang tải chậm: nên nén trước khi tải lên. */
    public static final long MAX_BYTES = 5L * 1024 * 1024;

    private static final int MAX_NAME_LENGTH = 100;

    /** Kết quả tải lên: url để gán vào ảnh đại diện. */
    public record UploadedBlogImage(Long id, String url, String fileName, String contentType, long sizeBytes) {}

    private final BlogImageRepository repository;

    public BlogImageService(BlogImageRepository repository) {
        this.repository = repository;
    }

    @Transactional
    public UploadedBlogImage upload(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Chưa chọn file ảnh");
        }
        if (file.getSize() > MAX_BYTES) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Ảnh lớn quá " + MAX_BYTES / 1024 / 1024 + " MB: hãy nén hoặc thu nhỏ ảnh rồi tải lại"
            );
        }
        byte[] data;
        try {
            data = file.getBytes();
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Không đọc được file ảnh", e);
        }
        String type = detectType(data);
        if (type == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Chỉ nhận ảnh JPEG, PNG, WebP, GIF, AVIF");
        }
        BlogImage image = new BlogImage();
        image.setFileName(fileName(file.getOriginalFilename(), type));
        image.setContentType(type);
        image.setData(data);
        image.setSizeBytes((long) data.length);
        image.setCreatedAt(Instant.now());
        image.setCreatedBy(SecurityUtils.getCurrentUserLogin().orElse(null));
        BlogImage saved = repository.save(image);
        return new UploadedBlogImage(saved.getId(), url(saved), saved.getFileName(), type, data.length);
    }

    @Transactional(readOnly = true)
    public Optional<BlogImage> find(Long id) {
        return repository.findById(id);
    }

    public static String url(BlogImage image) {
        return PUBLIC_PATH + image.getId() + "/" + image.getFileName();
    }

    /** Kiểu ảnh theo chữ ký đầu file; không phải ảnh raster được phép → null. */
    static String detectType(byte[] d) {
        if (startsWith(d, 0, 0xFF, 0xD8, 0xFF)) {
            return "image/jpeg";
        }
        if (startsWith(d, 0, 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A)) {
            return "image/png";
        }
        if (ascii(d, 0, "GIF87a") || ascii(d, 0, "GIF89a")) {
            return "image/gif";
        }
        if (ascii(d, 0, "RIFF") && ascii(d, 8, "WEBP")) {
            return "image/webp";
        }
        if (ascii(d, 4, "ftyp") && (ascii(d, 8, "avif") || ascii(d, 8, "avis"))) {
            return "image/avif";
        }
        return null;
    }

    /** "Bạc đạn 1.JPG" → "bac-dan-1.jpg"; đuôi theo kiểu thật của file, không theo tên gửi lên. */
    static String fileName(String original, String type) {
        String base = original == null ? "" : original.replaceAll("\\.[^.]*$", "");
        String slug = AdministrativeUnits.slugify(base);
        if (slug.length() > MAX_NAME_LENGTH) {
            slug = slug.substring(0, MAX_NAME_LENGTH).replaceAll("-+$", "");
        }
        return (slug.isEmpty() ? "anh" : slug) + "." + extension(type);
    }

    private static String extension(String type) {
        return switch (type) {
            case "image/jpeg" -> "jpg";
            case "image/png" -> "png";
            case "image/gif" -> "gif";
            case "image/webp" -> "webp";
            default -> "avif";
        };
    }

    private static boolean startsWith(byte[] d, int offset, int... expected) {
        if (d.length < offset + expected.length) {
            return false;
        }
        for (int i = 0; i < expected.length; i++) {
            if ((d[offset + i] & 0xFF) != expected[i]) {
                return false;
            }
        }
        return true;
    }

    private static boolean ascii(byte[] d, int offset, String text) {
        byte[] t = text.getBytes(StandardCharsets.US_ASCII);
        return d.length >= offset + t.length && Arrays.equals(d, offset, offset + t.length, t, 0, t.length);
    }
}
