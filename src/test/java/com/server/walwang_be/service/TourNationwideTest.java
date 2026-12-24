package com.server.walwang_be.service;

import com.server.walwang_be.client.TourApiClient;
import com.server.walwang_be.dto.NearbyPlaceResponse;
import com.server.walwang_be.entity.Store;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * 전국 확대: 주변 볼거리는 코스 가게의 지역을 부르고,
 * 매칭은 지점명이 서로 다르게 적힌 같은 브랜드를 잡는다.
 */
class TourNationwideTest {

    // ── 주변 볼거리 지역 ───────────────────────────────────────

    @Test
    void 주변_볼거리는_코스_가게의_지역을_부른다() {
        TourApiClient client = mock(TourApiClient.class);
        given(client.areaBasedList(eq("26"), eq("350"), any(), anyInt(), anyInt()))
                .willReturn(new TourApiClient.TourResponse(1, List.of(place("해운대 공원", 35.16, 129.16))));
        NearbyPlaceFinder finder = new NearbyPlaceFinder(new TourDataProvider(client));

        List<NearbyPlaceResponse> places = finder.around(List.of(store(35.16, 129.16, "26", "350")));

        assertThat(places).extracting(NearbyPlaceResponse::title).containsExactly("해운대 공원");
        verify(client, never()).areaBasedList(eq("11"), eq("200"), any(), anyInt(), anyInt());
    }

    @Test
    void 코드가_없는_가게면_지금처럼_성동구를_부른다() {
        TourApiClient client = mock(TourApiClient.class);
        given(client.areaBasedList(anyString(), anyString(), any(), anyInt(), anyInt()))
                .willReturn(new TourApiClient.TourResponse(0, List.of()));
        NearbyPlaceFinder finder = new NearbyPlaceFinder(new TourDataProvider(client));

        finder.around(List.of(store(37.544, 127.056, null, null)));

        verify(client).areaBasedList(eq("11"), eq("200"), any(), anyInt(), anyInt());
    }

    @Test
    void 세종은_시도코드_36110_하나로_부른다() {
        TourApiClient client = mock(TourApiClient.class);
        given(client.areaBasedList(eq("36110"), isNull(), any(), anyInt(), anyInt()))
                .willReturn(new TourApiClient.TourResponse(1, List.of(place("고복자연공원", 36.59, 127.22))));

        List<Map<String, Object>> items = new TourDataProvider(client)
                .items(new TourDataProvider.Region("36", "110"));

        assertThat(items).hasSize(1);
        verify(client, never()).areaBasedList(eq("36"), any(), any(), anyInt(), anyInt());
    }

    // ── 적재한 동반 데이터 (KAN-89) ──────────────────────────────

    @Test
    void 적재_데이터로_확인된_가게는_공사_목록에_없어도_지도_코스_자격을_얻는다() {
        Store kcisa = store(35.16, 129.16, "26", "350");
        com.server.walwang_be.repo.StoreRepository storeRepository =
                mock(com.server.walwang_be.repo.StoreRepository.class);
        given(storeRepository.findWithinRadius(org.mockito.ArgumentMatchers.anyDouble(),
                org.mockito.ArgumentMatchers.anyDouble(), anyInt()))
                .willReturn(List.of(kcisa));
        com.server.walwang_be.repo.StorePetInfoRepository petInfo =
                mock(com.server.walwang_be.repo.StorePetInfoRepository.class);
        given(petInfo.findStoreIdsWithin(35.16, 129.16, 1000)).willReturn(List.of(kcisa.getStoreId()));
        TourApiClient client = mock(TourApiClient.class);
        // 공사 API 가 실패해도 적재 데이터 쪽은 그대로 나온다.
        given(client.areaBasedList(anyString(), anyString(), any(), anyInt(), anyInt()))
                .willThrow(new IllegalStateException("공사 API 503"));
        TourVerifier verifier = new TourVerifier(new TourDataProvider(client),
                new TourStoreMatcher(storeRepository), storeRepository, petInfo);

        TourVerifier.Scope scope = verifier.within(35.16, 129.16, 1000);

        assertThat(scope.isVerified(kcisa)).isTrue();
    }

    // ── 지점명이 다른 같은 브랜드 ───────────────────────────────

    @Test
    void 브랜드로_시작하고_점으로_끝나면_같은_곳으로_본다() {
        assertThat(TourStoreMatcher.sameBrandOtherBranch("메가커피", "메가커피해운대중동점")).isTrue();
    }

    @Test
    void 지점명이_없거나_브랜드가_짧으면_보지_않는다() {
        assertThat(TourStoreMatcher.sameBrandOtherBranch("메가커피", "메가커피")).isFalse();
        assertThat(TourStoreMatcher.sameBrandOtherBranch("메가커피", "메가커피로스터리")).isFalse();
        assertThat(TourStoreMatcher.sameBrandOtherBranch("카페", "카페해운대점")).isFalse();
        assertThat(TourStoreMatcher.sameBrandOtherBranch("메가커피", "빽다방해운대점")).isFalse();
    }

    @Test
    void 매칭은_30m_안의_지점명만_다른_가게를_잡는다() {
        Store branch = store(35.1630, 129.1630, "26", "350");
        rename(branch, "메가커피해운대중동점");
        TourStoreMatcher matcher = new TourStoreMatcher(null);

        var result = matcher.matchAll(
                List.of(new TourStoreMatcher.TourPoint("메가커피 해운대점", 35.1631, 129.1630)),
                List.of(branch));

        assertThat(result.matched().values()).extracting(TourStoreMatcher.Match::storeId)
                .containsExactly(branch.getStoreId());
    }

    // ── 픽스처 ─────────────────────────────────────────────────

    private static Store store(double lat, double lng, String regnCd, String signguCd) {
        Store store = Store.builder().name("가게").type("cafe").address("주소").lat(lat).lng(lng).build();
        set(store, "storeId", UUID.randomUUID());
        set(store, "externalId", "sbiz:" + UUID.randomUUID());
        set(store, "ldongRegnCd", regnCd);
        set(store, "ldongSignguCd", signguCd);
        return store;
    }

    private static void rename(Store store, String name) {
        set(store, "name", name);
    }

    private static void set(Store store, String field, Object value) {
        try {
            var f = Store.class.getDeclaredField(field);
            f.setAccessible(true);
            f.set(store, value);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Map<String, Object> place(String title, double lat, double lng) {
        Map<String, Object> item = new HashMap<>();
        item.put("title", title);
        item.put("contenttypeid", "12");
        item.put("mapy", String.valueOf(lat));
        item.put("mapx", String.valueOf(lng));
        item.put("addr1", "부산 해운대구");
        return item;
    }
}
