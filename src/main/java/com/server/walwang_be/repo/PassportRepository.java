package com.server.walwang_be.repo;

import com.server.walwang_be.entity.Passport;
import com.server.walwang_be.entity.StampStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PassportRepository extends JpaRepository<Passport, UUID> {

    /**
     * 여권 목록. demo 축으로 거르지 않는다 — 시연 중에 찍힌 도장도 실제 모드에서 함께 보인다.
     * 도장은 리뷰의 is_demo를 물려받으므로, 리뷰 목록(ReviewRepository)과 축을 맞춘 것이다.
     */
    Page<Passport> findByUser_UserIdOrderByCreatedAtDesc(UUID userId, Pageable pageable);

    /**
     * 마이 화면의 "모은 도장 수". 목록은 페이징이라 총 개수를 따로 센다.
     * 목록과 같은 기준으로 세야 개수와 실제로 보이는 도장이 어긋나지 않는다.
     */
    long countByUser_UserId(UUID userId);

    /**
     * 여러 회원의 도장 수를 한 번에 (친구 목록). [userId, count] 행이고, 도장이 없는 회원은 빠진다.
     * 셈 기준은 countByUser_UserId 와 같다 — 마이 화면의 숫자와 친구 목록의 숫자가 어긋나면 안 된다.
     */
    @Query("select p.user.userId, count(p) from Passport p where p.user.userId in :userIds group by p.user.userId")
    List<Object[]> countByUserIds(@Param("userIds") java.util.Collection<UUID> userIds);

    /** 상세 화면에 리뷰 사진과 가게명이 함께 들어가므로 같이 끌어온다. */
    @EntityGraph(attributePaths = {"review", "store"})
    Optional<Passport> findWithReviewByPassportId(UUID passportId);

    /** 다른 회원의 여권 (KAN-42). 최신순, 전체 개수는 세지 않는다. */
    @Query("select p from Passport p where p.user.userId = :userId order by p.createdAt desc, p.passportId")
    Slice<Passport> findSliceByUser(@Param("userId") UUID userId, Pageable pageable);

    /**
     * 도장 생성이 끝나지 않은 채 남은 여권.
     *
     * 비동기 작업은 서버가 내려가면 그대로 사라지므로, 오래 PENDING인 것들을
     * 주기적으로 다시 집어야 영영 빈 도장으로 남지 않는다.
     */
    List<Passport> findTop20ByStatusAndCreatedAtBefore(StampStatus status, Instant before);

    /**
     * 스토리지에서 지워야 할 도장 파일 주소. 여권 행을 지우기 전에 챙겨 둔다 —
     * 행이 사라지면 어떤 파일을 올렸는지 알 방법이 없다.
     *
     * READY만 고른다. 실루엣을 실제로 올린 것은 그것뿐이고,
     * FALLBACK은 모두가 같은 정적 파일을 가리켜 지우면 남의 여권까지 깨진다.
     * PENDING은 아직 올린 파일이 없다.
     */
    @Query("""
            select p.stampUrl from Passport p
            where p.review.reviewId = :reviewId and p.status = com.server.walwang_be.entity.StampStatus.READY
            """)
    List<String> findStoredStampUrlsByReview(UUID reviewId);

    /** 탈퇴한 사람의 도장 파일 전부. 고르는 기준은 위와 같다. */
    @Query("""
            select p.stampUrl from Passport p
            where p.user.userId = :userId and p.status = com.server.walwang_be.entity.StampStatus.READY
            """)
    List<String> findStoredStampUrlsByUser(UUID userId);

    /** 리뷰가 지워지면 도장도 함께 사라진다. */
    void deleteByReview_ReviewId(UUID reviewId);

    /** 회원 탈퇴 시 함께 정리한다. */
    void deleteByUser_UserId(UUID userId);
}
