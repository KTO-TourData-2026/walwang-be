package com.server.walwang_be.repo;

import com.server.walwang_be.entity.FriendRequest;
import com.server.walwang_be.entity.FriendRequestStatus;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface FriendRequestRepository extends JpaRepository<FriendRequest, UUID> {

    /** 한 방향의 대기 중 요청. 같은 방향 대기 요청은 부분 unique 인덱스로 하나뿐이다. */
    Optional<FriendRequest> findByRequester_UserIdAndAddressee_UserIdAndStatus(
            UUID requesterId, UUID addresseeId, FriendRequestStatus status);

    /** 받은 요청함(box=received). 최신순, 보낸 사람을 함께 읽는다(N+1 방지). */
    @Query("""
            select r from FriendRequest r join fetch r.requester
            where r.addressee.userId = :userId and r.status = :status
            order by r.createdAt desc, r.requestId
            """)
    Slice<FriendRequest> findReceived(@Param("userId") UUID userId,
                                      @Param("status") FriendRequestStatus status, Pageable pageable);

    /** 보낸 요청함(box=sent). 최신순, 받은 사람을 함께 읽는다. */
    @Query("""
            select r from FriendRequest r join fetch r.addressee
            where r.requester.userId = :userId and r.status = :status
            order by r.createdAt desc, r.requestId
            """)
    Slice<FriendRequest> findSent(@Param("userId") UUID userId,
                                  @Param("status") FriendRequestStatus status, Pageable pageable);

    /** 받은 대기 요청이 하나라도 있는지. 받은 요청함을 한 번도 안 본 회원의 hasUnreadFriendRequest. */
    boolean existsByAddressee_UserIdAndStatus(UUID addresseeId, FriendRequestStatus status);

    /** 받은 요청함을 마지막으로 본 뒤 들어온 대기 요청이 있는지 (KAN-165). */
    boolean existsByAddressee_UserIdAndStatusAndCreatedAtAfter(UUID addresseeId, FriendRequestStatus status,
                                                               Instant after);

    /** 차단 (KAN-44). 두 사람 사이의 요청을 상태와 상관없이 모두 지운다 — 약관 제9조의2 5항. */
    @Modifying
    @Query("""
            delete from FriendRequest r
            where (r.requester.userId = :a and r.addressee.userId = :b)
               or (r.requester.userId = :b and r.addressee.userId = :a)
            """)
    int deleteAllBetween(@Param("a") UUID a, @Param("b") UUID b);

    /**
     * 처리방침 4조: 거절·취소된 요청은 처리일로부터 30일 뒤 파기.
     * 수락된 요청은 수락할 때 바로 지운다(친구 관계로 전환) — 여기 걸릴 일이 없다.
     */
    @Modifying
    @Query("""
            delete from FriendRequest r
            where r.status in (com.server.walwang_be.entity.FriendRequestStatus.REJECTED,
                               com.server.walwang_be.entity.FriendRequestStatus.CANCELED)
              and r.respondedAt < :before
            """)
    int deleteResolvedBefore(@Param("before") Instant before);
}
