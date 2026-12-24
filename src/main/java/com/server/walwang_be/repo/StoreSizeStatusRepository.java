package com.server.walwang_be.repo;

import com.server.walwang_be.entity.StoreSizeStatus;
import com.server.walwang_be.entity.StoreSizeStatusId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.Modifying;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface StoreSizeStatusRepository
        extends JpaRepository<StoreSizeStatus, StoreSizeStatusId> {

    /**
     * demo를 빼고 읽는 메서드는 두지 않는다. 축을 빼면 (가게, 크기)당 두 행이 다 딸려 와
     * 시연 집계와 실제 집계가 섞이는데, 그게 눈에 띄는 건 화면에 잘못된 등급이 뜬 뒤다.
     * 컴파일 단계에서 막으려고 축이 없는 조회 자체를 없앴다.
     */
    List<StoreSizeStatus> findByStore_StoreIdAndDemo(UUID storeId, boolean demo);

    /** 지도 핀 목록처럼 여러 가게의 상태가 한 번에 필요할 때 쓴다(N+1 방지). */
    List<StoreSizeStatus> findByStore_StoreIdInAndDemo(Collection<UUID> storeIds, boolean demo);

    /**
     * 가게의 (크기, 축) 행이 없으면 0 으로 만든다 (KAN-83). 이미 있으면 아무것도 하지 않는다.
     * 새로 적재한 가게는 시드 SQL 을 다시 돌리기 전까지 행이 없어, 첫 리뷰가 들어와도 재집계가 고칠 행이 없었다.
     * 같은 가게에 첫 리뷰 두 개가 동시에 와도 ON CONFLICT 가 받아 준다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = false)
    @Query(value = """
            INSERT INTO store_size_status (store_id, size, is_demo, possible_score, impossible_score,
                                           possible_count, impossible_count, last_verified_at, updated_at)
            VALUES (:storeId, :size, :demo, 0, 0, 0, 0, NULL, now())
            ON CONFLICT (store_id, size, is_demo) DO NOTHING
            """, nativeQuery = true)
    void insertIfAbsent(@Param("storeId") UUID storeId, @Param("size") String size, @Param("demo") boolean demo);
}
