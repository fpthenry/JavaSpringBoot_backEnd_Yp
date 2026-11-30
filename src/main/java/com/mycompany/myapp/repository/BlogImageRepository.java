package com.mycompany.myapp.repository;

import com.mycompany.myapp.domain.BlogImage;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

/** Viết tay: ảnh bài viết tải lên từ trang soạn bài. */
@Repository
public interface BlogImageRepository extends JpaRepository<BlogImage, Long> {}
