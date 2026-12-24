package com.server.walwang_be.repo;

import com.server.walwang_be.entity.ReceiptFingerprint;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;

public interface ReceiptFingerprintRepository extends JpaRepository<ReceiptFingerprint, String> {

    boolean existsByImageHash(String imageHash);

    /** 보유 기간(처리방침 4조, 후기 등록일로부터 1년)이 지난 지문을 지운다. 지운 행 수를 돌려준다. */
    @Modifying
    @Query("delete from ReceiptFingerprint f where f.createdAt < :threshold")
    int deleteCreatedBefore(@Param("threshold") Instant threshold);
}
