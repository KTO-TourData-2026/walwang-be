package com.server.walwang_be.service;

import com.server.walwang_be.entity.Store;
import com.server.walwang_be.repo.StoreRepository;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 격자 후보 찾기(PoolIndex)가 예전 방식 — pool 전체를 순서대로 훑고 거리순 안정 정렬 — 과
 * 같은 후보를 같은 순서로 내는지 본다. 같은 좌표(같은 건물) 가게가 많아야 순서 차이가 드러난다.
 */
class TourStoreMatcherIndexTest {

    private static final double CENTER_LAT = 37.4979;
    private static final double CENTER_LNG = 127.0276;
    private static final String[] NAMES = {"메가커피", "스타벅스 강남점", "멍카페", "올리브영", "김밥천국", "카페 도그", "다이소"};

    @Test
    void 격자로_찾은_후보와_순서가_전체를_훑은_결과와_같다() {
        Random random = new Random(42);
        List<Store> pool = new ArrayList<>();
        for (int i = 0; i < 4000; i++) {
            double lat = CENTER_LAT + (random.nextDouble() - 0.5) * 0.05;
            double lng = CENTER_LNG + (random.nextDouble() - 0.5) * 0.06;
            int copies = random.nextInt(10) == 0 ? 4 : 1;   // 같은 건물에 여러 가게
            for (int c = 0; c < copies; c++) {
                pool.add(store(NAMES[random.nextInt(NAMES.length)], lat, lng));
            }
        }
        // 칸 경계·좌표 그대로 겹치는 지점도 섞는다
        List<TourStoreMatcher.TourPoint> points = new ArrayList<>();
        for (int i = 0; i < 300; i++) {
            Store near = pool.get(random.nextInt(pool.size()));
            boolean exact = random.nextBoolean();
            points.add(new TourStoreMatcher.TourPoint("지점" + i,
                    exact ? near.getLat() : near.getLat() + (random.nextDouble() - 0.5) * 0.004,
                    exact ? near.getLng() : near.getLng() + (random.nextDouble() - 0.5) * 0.004));
        }
        points.add(new TourStoreMatcher.TourPoint("칸경계", 37.497, 127.026));

        TourStoreMatcher.PoolIndex index = TourStoreMatcher.PoolIndex.of(pool);
        for (double radius : new double[]{TourStoreMatcher.WIDE_RADIUS_METERS, TourStoreMatcher.TIGHT_RADIUS_METERS}) {
            for (TourStoreMatcher.TourPoint point : points) {
                List<StoreRepository.NearbyStore> expected = bruteForce(pool, point, radius);
                List<StoreRepository.NearbyStore> actual = index.nearby(point, radius);

                assertThat(actual).extracting(StoreRepository.NearbyStore::getStoreId)
                        .containsExactlyElementsOf(expected.stream().map(StoreRepository.NearbyStore::getStoreId).toList());
                assertThat(actual).extracting(StoreRepository.NearbyStore::getDistance)
                        .containsExactlyElementsOf(expected.stream().map(StoreRepository.NearbyStore::getDistance).toList());
            }
        }
    }

    @Test
    void 도심_반경_5km_규모도_몇_초_안에_끝난다() {
        Random random = new Random(7);
        List<Store> pool = new ArrayList<>();
        for (int i = 0; i < 60_000; i++) {
            pool.add(store(NAMES[random.nextInt(NAMES.length)] + i % 500,
                    CENTER_LAT + (random.nextDouble() - 0.5) * 0.1,
                    CENTER_LNG + (random.nextDouble() - 0.5) * 0.12));
        }
        List<TourStoreMatcher.TourPoint> points = new ArrayList<>();
        for (int i = 0; i < 400; i++) {
            points.add(new TourStoreMatcher.TourPoint(NAMES[random.nextInt(NAMES.length)] + i,
                    CENTER_LAT + (random.nextDouble() - 0.5) * 0.1,
                    CENTER_LNG + (random.nextDouble() - 0.5) * 0.12));
        }

        long startedAt = System.currentTimeMillis();
        new TourStoreMatcher(null).matchAll(points, pool);
        long elapsed = System.currentTimeMillis() - startedAt;

        System.out.println("matchAll 후보 60,000 x 지점 400: " + elapsed + "ms");
        assertThat(elapsed).isLessThan(15_000);
    }

    /** 예전 nearby 그대로: pool 순서대로 훑고 거리순 안정 정렬. */
    private static List<StoreRepository.NearbyStore> bruteForce(List<Store> pool, TourStoreMatcher.TourPoint point, double radius) {
        List<Found> found = new ArrayList<>();
        for (Store store : pool) {
            double distance = GeoDistance.between(point.lat(), point.lng(), store.getLat(), store.getLng());
            if (distance <= radius) {
                found.add(new Found(store.getStoreId(), distance));
            }
        }
        found.sort(Comparator.comparingDouble(Found::getDistance));
        return new ArrayList<>(found);
    }

    private record Found(UUID storeId, double distance) implements StoreRepository.NearbyStore {
        @Override public UUID getStoreId() { return storeId; }
        @Override public String getExternalId() { return null; }
        @Override public String getName() { return null; }
        @Override public String getAddress() { return null; }
        @Override public double getDistance() { return distance; }
    }

    private static Store store(String name, double lat, double lng) {
        Store store = Store.builder().name(name).type("cafe").address("서울 강남구").lat(lat).lng(lng).build();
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
