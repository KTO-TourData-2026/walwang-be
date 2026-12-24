package com.server.walwang_be.service;

import com.server.walwang_be.dto.StoreDetailResponse;
import com.server.walwang_be.entity.BlindStatus;
import com.server.walwang_be.entity.Review;
import com.server.walwang_be.entity.Store;
import com.server.walwang_be.repo.ReviewRepository;
import com.server.walwang_be.repo.SavedStoreRepository;
import com.server.walwang_be.repo.StoreRepository;
import com.server.walwang_be.repo.StorePetInfoRepository;
import com.server.walwang_be.repo.StoreSizeStatusRepository;
import com.server.walwang_be.repo.StoreTagCountRepository;
import com.server.walwang_be.repo.UserRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * KAN-51 가게 API: 지도 limit·거리순, 상세 thumbnailUrls null 제거와 petInfoSource, 검색어 이스케이프.
 *
 * 거리순 검색 SQL(StoreRepository.searchNameNearest) 자체는 Postgres 가 있어야 돌아서 여기서 보지 않는다.
 */
class StoreApiKan51Test {

    private static final double LAT = 37.5445;
    private static final double LNG = 127.0560;
    private static final double METERS_PER_LAT = 111_195.0;

    // ── GET /stores limit ─────────────────────────────────────

    @Test
    void 지도는_가까운_순으로_limit_만큼만_준다() {
        Store far = store("먼 곳", 900);
        Store near = store("가까운 곳", 100);
        Store middle = store("중간", 500);
        TourVerifier verifier = mock(TourVerifier.class);
        given(verifier.within(anyDouble(), anyDouble(), anyInt())).willReturn(new TourVerifier.Scope(
                List.of(far, near, middle),
                Set.of(far.getStoreId(), near.getStoreId(), middle.getStoreId()), 3));
        StoreService storeService = mock(StoreService.class);
        MapStoreService map = new MapStoreService(verifier, storeService, mock(StoreSizeStatusRepository.class));

        map.findVerifiedNearby(LAT, LNG, 2000, null, false, 2);

        ArgumentCaptor<List<Store>> shown = ArgumentCaptor.captor();
        verify(storeService).toCards(shown.capture(), isNull(), eq(false));
        assertThat(shown.getValue()).extracting(Store::getName).containsExactly("가까운 곳", "중간");
    }

    @Test
    void limit_이_최댓값을_넘어도_300개까지만_준다() {
        List<Store> many = java.util.stream.IntStream.range(0, 320).mapToObj(i -> store("가게" + i, i)).toList();
        TourVerifier verifier = mock(TourVerifier.class);
        given(verifier.within(anyDouble(), anyDouble(), anyInt())).willReturn(new TourVerifier.Scope(
                many, many.stream().map(Store::getStoreId).collect(java.util.stream.Collectors.toSet()), 320));
        StoreService storeService = mock(StoreService.class);
        MapStoreService map = new MapStoreService(verifier, storeService, mock(StoreSizeStatusRepository.class));

        map.findVerifiedNearby(LAT, LNG, 5000, null, false, 1000);

        ArgumentCaptor<List<Store>> shown = ArgumentCaptor.captor();
        verify(storeService).toCards(shown.capture(), isNull(), eq(false));
        assertThat(shown.getValue()).hasSize(MapStoreService.MAX_LIMIT);
    }

    // ── GET /stores/{storeId} ────────────────────────────────

    @Test
    void 상세의_썸네일에서_null_을_뺀다() {
        Store store = store("가게", 0);
        Fixture fixture = new Fixture(store, false);
        List<Review> reviews = List.of(review("a.jpg"), review(null), review("b.jpg"));
        given(fixture.reviewRepository.findVisibleByStore(eq(store.getStoreId()), eq(BlindStatus.NORMAL), any(), any()))
                .willReturn(new org.springframework.data.domain.PageImpl<>(reviews));

        StoreDetailResponse detail = fixture.service.findDetail(store.getStoreId(), false, null);

        assertThat(detail.thumbnailUrls()).containsExactly("a.jpg", "b.jpg");
    }

    @Test
    void 공사_목록에_있으면_출처를_한국관광공사로_준다() {
        Store store = store("가게", 0);
        Fixture fixture = new Fixture(store, true);

        StoreDetailResponse detail = fixture.service.findDetail(store.getStoreId(), false, null);

        assertThat(detail.petVerified()).isTrue();
        assertThat(detail.petInfoSource()).isEqualTo("한국관광공사");
    }

    @Test
    void 공사_목록에_없으면_출처는_null() {
        Store store = store("가게", 0);
        Fixture fixture = new Fixture(store, false);

        StoreDetailResponse detail = fixture.service.findDetail(store.getStoreId(), false, null);

        assertThat(detail.petVerified()).isFalse();
        assertThat(detail.petInfoSource()).isNull();
    }

    @Test
    void 적재한_동반_정보가_있으면_그_출처를_주고_공사_API는_부르지_않는다() {
        Store store = store("가게", 0);
        Fixture fixture = new Fixture(store, false);
        given(fixture.petInfoRepository.findSourceByStoreId(store.getStoreId()))
                .willReturn(Optional.of("한국문화정보원"));

        StoreDetailResponse detail = fixture.service.findDetail(store.getStoreId(), false, null);

        assertThat(detail.petVerified()).isTrue();
        assertThat(detail.petInfoSource()).isEqualTo("한국문화정보원");
        verify(fixture.tourVerifier, never()).within(anyDouble(), anyDouble(), anyInt());
    }

    @Test
    void 적재한_동반_정보가_없으면_공사_목록으로_확인한다() {
        Store store = store("가게", 0);
        Fixture fixture = new Fixture(store, true);
        given(fixture.petInfoRepository.findSourceByStoreId(store.getStoreId())).willReturn(Optional.empty());

        StoreDetailResponse detail = fixture.service.findDetail(store.getStoreId(), false, null);

        assertThat(detail.petVerified()).isTrue();
        assertThat(detail.petInfoSource()).isEqualTo("한국관광공사");
    }

    // ── GET /stores/search 검색어 ────────────────────────────

    @Test
    void 검색어의_퍼센트와_밑줄은_글자_그대로_찾는다() {
        assertThat(StoreService.escapeLike("100%_카페\\")).isEqualTo("100\\%\\_카페\\\\");
        assertThat(StoreService.escapeLike("어니언")).isEqualTo("어니언");
    }

    @Test
    void 좌표를_주면_거리순_쿼리를_50건_상한으로_부른다() {
        Store store = store("가게", 0);
        Fixture fixture = new Fixture(store, false);

        fixture.service.searchNearest("카페", LAT, LNG, false);
        fixture.service.searchNearest("카페", LAT, LNG, true);

        verify(fixture.storeRepository).searchNameNearest("카페", LAT, LNG, 50);
        verify(fixture.storeRepository).searchDisplayNameNearest("카페", LAT, LNG, 50);
    }

    // ── 픽스처 ─────────────────────────────────────────────────

    private static final class Fixture {
        final StoreRepository storeRepository = mock(StoreRepository.class);
        final TourVerifier tourVerifier = mock(TourVerifier.class);
        final StoreSizeStatusRepository statusRepository = mock(StoreSizeStatusRepository.class);
        final StoreTagCountRepository tagRepository = mock(StoreTagCountRepository.class);
        final ReviewRepository reviewRepository = mock(ReviewRepository.class);
        final StorePetInfoRepository petInfoRepository = mock(StorePetInfoRepository.class);
        final StoreService service;

        Fixture(Store store, boolean petVerified) {
            given(storeRepository.findById(store.getStoreId())).willReturn(Optional.of(store));
            given(tagRepository.findByStore_StoreIdAndDemoOrderByCountDesc(any(), anyBoolean())).willReturn(List.of());
            given(statusRepository.findByStore_StoreIdAndDemo(any(), anyBoolean())).willReturn(List.of());
            given(statusRepository.findByStore_StoreIdInAndDemo(any(), anyBoolean())).willReturn(List.of());
            given(tagRepository.findByStore_StoreIdInAndDemo(any(), anyBoolean())).willReturn(List.of());
            given(reviewRepository.findVisibleByStore(any(), any(), any(), any()))
                    .willReturn(new org.springframework.data.domain.PageImpl<>(List.of()));
            given(tourVerifier.within(anyDouble(), anyDouble(), anyInt())).willReturn(new TourVerifier.Scope(
                    List.of(store), petVerified ? Set.of(store.getStoreId()) : Set.of(), 1));
            service = new StoreService(storeRepository, tourVerifier, statusRepository, tagRepository,
                    reviewRepository, mock(SavedStoreRepository.class), mock(UserRepository.class),
                    petInfoRepository);
        }
    }

    private static Review review(String thumbnailUrl) {
        Review review = mock(Review.class);
        given(review.getThumbnailUrl()).willReturn(thumbnailUrl);
        return review;
    }

    private static Store store(String name, double northMeters) {
        Store store = Store.builder().name(name).type("카페").address("서울 성동구")
                .lat(LAT + northMeters / METERS_PER_LAT).lng(LNG).build();
        try {
            var field = Store.class.getDeclaredField("storeId");
            field.setAccessible(true);
            field.set(store, UUID.randomUUID());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        return store;
    }
}
