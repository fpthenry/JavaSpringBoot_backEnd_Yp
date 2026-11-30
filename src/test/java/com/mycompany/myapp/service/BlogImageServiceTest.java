package com.mycompany.myapp.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.mycompany.myapp.domain.BlogImage;
import com.mycompany.myapp.repository.BlogImageRepository;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.server.ResponseStatusException;

/** Viết tay: kiểm tra kiểu ảnh theo nội dung file và tên file trong URL. */
class BlogImageServiceTest {

    private static final byte[] PNG = { (byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 13 };
    private static final byte[] JPEG = { (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 16 };

    @Test
    void detectsTypeFromContent() {
        assertThat(BlogImageService.detectType(PNG)).isEqualTo("image/png");
        assertThat(BlogImageService.detectType(JPEG)).isEqualTo("image/jpeg");
        assertThat(BlogImageService.detectType("GIF89a....".getBytes(StandardCharsets.US_ASCII))).isEqualTo("image/gif");
        assertThat(BlogImageService.detectType("RIFF\0\0\0\0WEBPVP8 ".getBytes(StandardCharsets.US_ASCII))).isEqualTo("image/webp");
        assertThat(BlogImageService.detectType("\0\0\0\u001cftypavif".getBytes(StandardCharsets.US_ASCII))).isEqualTo("image/avif");
    }

    @Test
    void rejectsNonImagesWhateverTheirName() {
        assertThat(BlogImageService.detectType("<html><script>alert(1)</script>".getBytes(StandardCharsets.UTF_8))).isNull();
        assertThat(BlogImageService.detectType("<svg xmlns=\"http://www.w3.org/2000/svg\"/>".getBytes(StandardCharsets.UTF_8))).isNull();
        assertThat(BlogImageService.detectType(new byte[] { (byte) 0xFF })).isNull();
        assertThat(BlogImageService.detectType(new byte[0])).isNull();
    }

    @Test
    void fileNameIsAsciiWithRealExtension() {
        assertThat(BlogImageService.fileName("Bạc đạn 1.JPG", "image/jpeg")).isEqualTo("bac-dan-1.jpg");
        assertThat(BlogImageService.fileName("Đồ dùng gia đình.png", "image/png")).isEqualTo("do-dung-gia-dinh.png");
        // Đuôi theo nội dung thật, không theo tên gửi lên
        assertThat(BlogImageService.fileName("anh.jpg", "image/webp")).isEqualTo("anh.webp");
        assertThat(BlogImageService.fileName("!!!.png", "image/png")).isEqualTo("anh.png");
        assertThat(BlogImageService.fileName(null, "image/gif")).isEqualTo("anh.gif");
        assertThat(BlogImageService.fileName("a".repeat(300) + ".png", "image/png")).hasSize(104);
    }

    @Test
    void uploadSavesImageAndReturnsPublicUrl() {
        BlogImageRepository repository = mock(BlogImageRepository.class);
        when(repository.save(any())).thenAnswer(call -> {
            BlogImage image = call.getArgument(0);
            image.setId(42L);
            return image;
        });
        var uploaded = new BlogImageService(repository).upload(new MockMultipartFile("file", "Bánh ngọt.png", "image/png", PNG));
        assertThat(uploaded.url()).isEqualTo("/api/public/v1/media/blog-images/42/banh-ngot.png");
        assertThat(uploaded.contentType()).isEqualTo("image/png");
        assertThat(uploaded.sizeBytes()).isEqualTo(PNG.length);
    }

    @Test
    void uploadRejectsDisguisedHtmlAndOversizedFiles() {
        BlogImageRepository repository = mock(BlogImageRepository.class);
        BlogImageService service = new BlogImageService(repository);
        byte[] html = "<html>x</html>".getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> service.upload(new MockMultipartFile("file", "a.jpg", "image/jpeg", html))).isInstanceOf(
            ResponseStatusException.class
        );
        byte[] big = new byte[(int) BlogImageService.MAX_BYTES + 1];
        System.arraycopy(PNG, 0, big, 0, PNG.length);
        assertThatThrownBy(() -> service.upload(new MockMultipartFile("file", "big.png", "image/png", big))).isInstanceOf(
            ResponseStatusException.class
        );
        verify(repository, never()).save(any());
    }
}
