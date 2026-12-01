package com.mycompany.myapp.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.mycompany.myapp.repository.GalleryOrderRepository;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.web.server.ResponseStatusException;

/** Viết tay: thứ tự banner trong một vị trí (banner mới đứng đầu, kéo thả). */
class GalleryOrderServiceTest {

    private GalleryOrderRepository repository;
    private GalleryOrderService service;

    @BeforeEach
    void setUp() {
        repository = mock(GalleryOrderRepository.class);
        service = new GalleryOrderService(repository);
        when(repository.findIdsInOrder(7L)).thenReturn(List.of(10L, 11L, 12L));
    }

    @Test
    void newBannerGoesFirstAndOthersKeepTheirOrder() {
        when(repository.findGalleryId(12L)).thenReturn(Optional.of(7L));
        service.placeFirst(12L);
        InOrder order = inOrder(repository);
        order.verify(repository).setDisplayOrder(12L, 1);
        order.verify(repository).setDisplayOrder(10L, 2);
        order.verify(repository).setDisplayOrder(11L, 3);
    }

    @Test
    void reorderNumbersTheWholePositionFromOne() {
        service.reorder(7L, List.of(11L, 12L, 10L));
        verify(repository).setDisplayOrder(11L, 1);
        verify(repository).setDisplayOrder(12L, 2);
        verify(repository).setDisplayOrder(10L, 3);
    }

    @Test
    void staleListIsRejectedWithoutChangingAnything() {
        // Thiếu một banner (người khác vừa thêm), lẫn banner vị trí khác, trùng id
        for (List<Long> ids : List.of(List.of(10L, 11L), List.of(10L, 11L, 99L), List.of(10L, 10L, 11L))) {
            assertThatThrownBy(() -> service.reorder(7L, ids)).isInstanceOf(ResponseStatusException.class);
        }
        verify(repository, never()).setDisplayOrder(anyLong(), anyInt());
    }
}
