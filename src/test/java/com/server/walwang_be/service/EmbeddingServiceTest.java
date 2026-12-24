package com.server.walwang_be.service;

import com.server.walwang_be.client.EmbeddingClient;
import com.server.walwang_be.entity.Store;
import com.server.walwang_be.entity.StoreTag;
import com.server.walwang_be.entity.StoreTagCount;
import com.server.walwang_be.repo.PlaceEmbeddingRepository;
import com.server.walwang_be.repo.ReviewRepository;
import com.server.walwang_be.repo.StoreRepository;
import com.server.walwang_be.repo.StoreTagCountRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class EmbeddingServiceTest {

    private final EmbeddingClient client = mock(EmbeddingClient.class);
    private final StoreRepository storeRepository = mock(StoreRepository.class);
    private final StoreTagCountRepository tagRepository = mock(StoreTagCountRepository.class);
    private final ReviewRepository reviewRepository = mock(ReviewRepository.class);
    private final PlaceEmbeddingRepository embeddingRepository = mock(PlaceEmbeddingRepository.class);
    private final EmbeddingService service =
            new EmbeddingService(client, storeRepository, tagRepository, reviewRepository, embeddingRepository);

    private final UUID storeId = UUID.randomUUID();

    @Test
    void 공개_리뷰와_상위_태그로_벡터를_받아_실제_축에_저장한다() {
        Store store = Store.builder().name("멍카페").type("cafe").address("주소").lat(37.5).lng(127.0).build();
        given(storeRepository.findById(storeId)).willReturn(Optional.of(store));
        given(reviewRepository.findEmbeddingTexts(eq(storeId), any())).willReturn(List.of("마당이 넓어요"));
        StoreTagCount quiet = tag(StoreTag.QUIET, 3);
        StoreTagCount zero = tag(StoreTag.LAWN, 0);
        given(tagRepository.findByStore_StoreIdAndDemoOrderByCountDesc(storeId, false)).willReturn(List.of(quiet, zero));
        float[] vector = new float[EmbeddingClient.DIMENSION];
        given(client.store(any())).willReturn(Optional.of(vector));

        service.refresh(storeId);

        ArgumentCaptor<EmbeddingClient.StoreText> sent = ArgumentCaptor.forClass(EmbeddingClient.StoreText.class);
        verify(client).store(sent.capture());
        assertThat(sent.getValue()).isEqualTo(
                new EmbeddingClient.StoreText("멍카페", "cafe", List.of("QUIET"), List.of("마당이 넓어요")));
        verify(embeddingRepository).upsert(storeId, false, vector);
    }

    @Test
    void 공개_리뷰가_없으면_AI를_부르지_않고_벡터를_지운다() {
        Store store = Store.builder().name("멍카페").type("cafe").address("주소").lat(37.5).lng(127.0).build();
        given(storeRepository.findById(storeId)).willReturn(Optional.of(store));
        given(reviewRepository.findEmbeddingTexts(eq(storeId), any())).willReturn(List.of());

        service.refresh(storeId);

        verify(client, never()).store(any());
        verify(embeddingRepository).delete(storeId, false);
    }

    @Test
    void AI_장애는_삼키고_저장하지_않는다() {
        Store store = Store.builder().name("멍카페").type("cafe").address("주소").lat(37.5).lng(127.0).build();
        given(storeRepository.findById(storeId)).willReturn(Optional.of(store));
        given(reviewRepository.findEmbeddingTexts(eq(storeId), any())).willReturn(List.of("좋아요"));
        given(client.store(any())).willThrow(new EmbeddingClient.EmbeddingUnavailableException("down", null));

        service.refreshAsync(storeId);

        verify(embeddingRepository, never()).upsert(any(), anyBoolean(), any());
    }

    private static StoreTagCount tag(StoreTag tag, int count) {
        StoreTagCount tagCount = mock(StoreTagCount.class);
        given(tagCount.getTag()).willReturn(tag);
        given(tagCount.getCount()).willReturn(count);
        return tagCount;
    }
}
