package com.server.walwang_be.repo;

import com.server.walwang_be.entity.StorePetInfo;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface StorePetInfoRepository extends JpaRepository<StorePetInfo, UUID> {

    /** 상세 배지에는 출처만 필요하다. 세부 값까지 읽지 않는다. */
    @Query("select p.source from StorePetInfo p where p.storeId = :storeId")
    Optional<String> findSourceByStoreId(@Param("storeId") UUID storeId);

    /**
     * 중심에서 radius(미터) 안에 있는, 적재 데이터로 동반이 확인된 가게 id.
     * 지도·코스·대안이 공사 매칭 결과와 합쳐 쓴다(TourVerifier.within). stores.geog 의 GiST 인덱스를 탄다.
     */
    @Query(value = """
            SELECT p.store_id FROM store_pet_info p
              JOIN stores s ON s.store_id = p.store_id
             WHERE ST_DWithin(s.geog, ST_SetSRID(ST_MakePoint(:lng, :lat), 4326)::geography, :radius)
            """, nativeQuery = true)
    List<UUID> findStoreIdsWithin(@Param("lat") double lat, @Param("lng") double lng,
                                  @Param("radius") double radius);
}
