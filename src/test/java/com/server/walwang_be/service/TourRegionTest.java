package com.server.walwang_be.service;

import com.server.walwang_be.client.TourApiClient;
import com.server.walwang_be.entity.Store;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * KAN-51 공사 API 를 요청 좌표 근처 가게의 법정동 코드로 부르는지.
 *
 * 실제 공사 API 응답(다른 구의 건수, 쪽 넘김)은 여기서 확인하지 않는다 — 개발 키로 따로 확인한다.
 */
class TourRegionTest {

    private static final TourDataProvider.Region GANGNAM = new TourDataProvider.Region("11", "680");

    // ── regionsOf ─────────────────────────────────────────────

    @Test
    void 법정동_코드가_있는_가게만이면_그_지역만_부른다() {
        List<Store> pool = List.of(store("11", "680"), store("11", "680"), store("11", "650"));

        assertThat(TourVerifier.regionsOf(pool)).containsExactly(
                GANGNAM, new TourDataProvider.Region("11", "650"));
    }

    @Test
    void 코드가_없는_가게가_섞이면_성동구를_함께_부른다() {
        List<Store> pool = List.of(store("11", "680"), store(null, null));

        assertThat(TourVerifier.regionsOf(pool)).containsExactly(GANGNAM, TourDataProvider.SEONGDONG);
    }

    @Test
    void 코드가_하나도_없으면_지금처럼_성동구만_부른다() {
        assertThat(TourVerifier.regionsOf(List.of(store(null, null), store(" ", "200"))))
                .containsExactly(TourDataProvider.SEONGDONG);
    }

    @Test
    void 주변에_가게가_없으면_부르지_않는다() {
        assertThat(TourVerifier.regionsOf(List.of())).isEmpty();
    }

    // ── TourDataProvider ─────────────────────────────────────

    @Test
    void 같은_요청에서_같은_지역은_한_번만_부른다() {
        TourApiClient client = mock(TourApiClient.class);
        given(client.areaBasedList(eq("11"), eq("680"), any(), anyInt(), anyInt(), anyBoolean()))
                .willReturn(new TourApiClient.TourResponse(1, List.of(item("강남 가게"))));
        TourDataProvider provider = new TourDataProvider(client);

        provider.points(List.of(GANGNAM));
        List<TourStoreMatcher.TourPoint> points = provider.points(List.of(GANGNAM, GANGNAM));

        assertThat(points).extracting(TourStoreMatcher.TourPoint::title).containsExactly("강남 가게");
        verify(client, times(1)).areaBasedList(eq("11"), eq("680"), any(), anyInt(), anyInt(), anyBoolean());
    }

    @Test
    void 한_쪽에_다_안_오면_다음_쪽을_부른다() {
        TourApiClient client = mock(TourApiClient.class);
        List<Map<String, Object>> firstPage = new ArrayList<>();
        for (int i = 0; i < 500; i++) {
            firstPage.add(item("가게" + i));
        }
        given(client.areaBasedList(eq("11"), eq("680"), any(), eq(500), eq(1), anyBoolean()))
                .willReturn(new TourApiClient.TourResponse(501, firstPage));
        given(client.areaBasedList(eq("11"), eq("680"), any(), eq(500), eq(2), anyBoolean()))
                .willReturn(new TourApiClient.TourResponse(501, List.of(item("마지막"))));

        assertThat(new TourDataProvider(client).items(GANGNAM)).hasSize(501);
    }

    @Test
    void 한_지역이_실패해도_다른_지역은_쓴다() {
        TourApiClient client = mock(TourApiClient.class);
        willThrow(new IllegalStateException("공사 API 503"))
                .given(client).areaBasedList(eq("11"), eq("680"), any(), anyInt(), anyInt(), anyBoolean());
        given(client.areaBasedList(eq("11"), eq("200"), any(), anyInt(), anyInt(), anyBoolean()))
                .willReturn(new TourApiClient.TourResponse(1, List.of(item("성동 가게"))));

        List<TourStoreMatcher.TourPoint> points = new TourDataProvider(client)
                .points(List.of(GANGNAM, TourDataProvider.SEONGDONG));

        assertThat(points).extracting(TourStoreMatcher.TourPoint::title).containsExactly("성동 가게");
    }

    // ── 픽스처 ─────────────────────────────────────────────────

    private static Store store(String regnCd, String signguCd) {
        Store store = Store.builder().name("가게").type("카페").address("서울").lat(37.5).lng(127.0).build();
        set(store, "storeId", UUID.randomUUID());
        set(store, "ldongRegnCd", regnCd);
        set(store, "ldongSignguCd", signguCd);
        return store;
    }

    private static void set(Store store, String name, Object value) {
        try {
            var field = Store.class.getDeclaredField(name);
            field.setAccessible(true);
            field.set(store, value);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Map<String, Object> item(String title) {
        return Map.of("title", title, "mapy", "37.5", "mapx", "127.0");
    }
}
