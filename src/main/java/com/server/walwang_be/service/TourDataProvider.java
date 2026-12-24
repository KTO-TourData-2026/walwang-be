package com.server.walwang_be.service;

import com.server.walwang_be.client.TourApiClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.context.annotation.RequestScope;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * 한 요청 안에서 쓰는 공사 반려동물 동반 데이터. 지역(법정동 시도·시군구)별로 받는다.
 *
 * 어느 지역을 부를지는 요청 좌표 근처 가게의 법정동 코드로 정한다(TourVerifier, KAN-51).
 * 지금 쓰는 operation(areaBasedList2)만 쓰므로 운영계정 기능설명서에 새 operation 을 적지 않아도 된다.
 *
 * 요청마다 새로 만들어지고 응답이 나가면 버려진다 —
 * 여러 유저에게 재사용되는 캐시를 두면 공사 데이터를 우리가 보관하는 셈이 되어,
 * 저장했다고 볼 수 있는 여지가 생긴다.
 *
 * 같은 요청에서 두 번 이상 필요하면 그때만 결과를 나눠 쓴다.
 * 실패도 기억하지 않는다 — 다음 요청은 다시 시도한다.
 */
@Slf4j
@Component
@RequestScope
@RequiredArgsConstructor
public class TourDataProvider {

    /** 공사 API 의 법정동 코드 한 쌍. 서울 "11" / 성동구 "200" 같은 형식이다. */
    public record Region(String regnCd, String signguCd) {

        /**
         * 공사 API 에 넘길 값. 세종만 다르다.
         *
         * 소상공인 데이터는 세종 시군구코드 36110 을 다른 지역처럼 36 / 110 으로 나눠 갖지만,
         * 공사 API 는 세종을 시도코드 36110 하나로 받는다 — 36 + 110 으로 부르면 0건이다
         * (ldongCode2 목록과 areaBasedList2 응답으로 2026-12-21 확인: 36110 → 17건).
         */
        Region forTourApi() {
            if ("36".equals(regnCd)) {
                return new Region(SEJONG_REGN_CD, null);
            }
            return this;
        }
    }

    static final String SEJONG_REGN_CD = "36110";

    /** 가게에 법정동 코드가 아직 없을 때(전국 적재 전) 부르는 지역. 지금까지 서비스하던 곳이다. */
    public static final Region SEONGDONG = new Region("11", "200");

    /** 성동구 전체가 102건이다. 큰 구도 몇 쪽이면 끝난다. */
    private static final int PAGE_SIZE = 500;
    /** 한 지역에서 이 이상 넘기지 않는다 — 요청마다 부르는 구조라 호출 수가 곧 일일 한도다. */
    private static final int MAX_PAGES = 4;

    private final TourApiClient tourApiClient;

    /** 이 요청에서 이미 부른 지역. 성공이든 실패든 지역마다 한 번만 나간다. */
    private final Map<Region, List<Map<String, Object>>> itemsByRegion = new HashMap<>();

    /**
     * 한 지역의 전체 목록. 실패하면 빈 목록을 준다 —
     * 호출한 쪽은 그걸 "참고 정보 없음"으로 다루고 본래 응답을 그대로 내보낸다.
     */
    public List<Map<String, Object>> items(Region region) {
        return itemsByRegion.computeIfAbsent(region, this::fetch);
    }

    /**
     * 여러 지역의 전체 목록을 이어 붙인다. 같은 지역은 한 번만 넣는다.
     * 주변 볼거리(NearbyPlaceFinder)가 코스 가게들의 지역을 넘겨 쓴다.
     */
    public List<Map<String, Object>> items(Collection<Region> regions) {
        List<Map<String, Object>> all = new ArrayList<>();
        for (Region region : new LinkedHashSet<>(regions)) {
            all.addAll(items(region));
        }
        return all;
    }

    /**
     * 여러 지역의 매칭용 지점. 좌표가 있는 항목만 쓴다.
     *
     * 지도와 코스가 같은 목록을 쓴다 — 각자 변환하면 같은 요청에서 같은 일을 두 번 한다.
     * 좌표가 없는 항목은 견줄 기준이 없어 버린다.
     */
    public List<TourStoreMatcher.TourPoint> points(Collection<Region> regions) {
        List<TourStoreMatcher.TourPoint> points = new ArrayList<>();
        for (Region region : new LinkedHashSet<>(regions)) {
            points.addAll(toPoints(items(region)));
        }
        return points;
    }

    public List<TourStoreMatcher.TourPoint> seongdongPoints() {
        return points(List.of(SEONGDONG));
    }

    private List<Map<String, Object>> fetch(Region region) {
        try {
            List<Map<String, Object>> all = new ArrayList<>();
            for (int page = 1; page <= MAX_PAGES; page++) {
                Region call = region.forTourApi();
                TourApiClient.TourResponse response = tourApiClient
                        .areaBasedList(call.regnCd(), call.signguCd(), null, PAGE_SIZE, page);
                all.addAll(response.items());
                if (response.items().size() < PAGE_SIZE || all.size() >= response.totalCount()) {
                    return all;
                }
            }
            log.warn("공사 데이터가 {}쪽을 넘어 일부만 씁니다 region={}", MAX_PAGES, region);
            return all;
        } catch (RuntimeException e) {
            log.warn("공사 데이터 조회 실패, 빈 목록으로 응답합니다 region={}: {}", region, e.getMessage());
            return List.of();
        }
    }

    private List<TourStoreMatcher.TourPoint> toPoints(List<Map<String, Object>> source) {
        List<TourStoreMatcher.TourPoint> points = new ArrayList<>(source.size());
        for (Map<String, Object> item : source) {
            Double lat = toDouble(item.get("mapy"));
            Double lng = toDouble(item.get("mapx"));
            if (lat != null && lng != null) {
                points.add(new TourStoreMatcher.TourPoint(
                        String.valueOf(item.get("title")), lat, lng));
            }
        }
        return points;
    }

    /** mapx/mapy는 JSON에서 문자열로 온다. */
    private Double toDouble(Object value) {
        if (value == null) {
            return null;
        }
        try {
            String text = String.valueOf(value).trim();
            return text.isEmpty() ? null : Double.valueOf(text);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
