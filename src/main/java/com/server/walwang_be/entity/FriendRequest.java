package com.server.walwang_be.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;

import java.time.Instant;
import java.util.UUID;

/**
 * 친구 요청.
 *
 * 같은 두 사람 사이에 대기 중(PENDING) 요청은 하나만 있을 수 있다. JPA 로는 부분 unique 를
 * 표현할 수 없어 db/schema-1222-features.sql 의 uk_friend_requests_pending 인덱스가 막는다.
 * 반대 방향 요청이 이미 있으면 새로 만들지 않고 그 요청을 수락한다(서비스 책임).
 *
 * 거절·취소는 상태만 바꾸고 responded_at 기준 30일 뒤 청소한다(결정됨).
 * 수락된 행을 남길지는 청소 작업을 만들 때 정한다 — 친구 관계는 friendships 가 따로 갖는다.
 *
 * 어느 쪽이든 탈퇴하면 DB 가 함께 지운다(ON DELETE CASCADE).
 */
@Entity
@Table(name = "friend_requests")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class FriendRequest {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "request_id")
    private UUID requestId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "requester_id", nullable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    private User requester;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "addressee_id", nullable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    private User addressee;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private FriendRequestStatus status;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    /** 수락·거절·취소된 시각. 대기 중이면 비어 있다. 30일 청소의 기준이다. */
    @Column(name = "responded_at")
    private Instant respondedAt;

    @Builder
    private FriendRequest(User requester, User addressee) {
        this.requester = requester;
        this.addressee = addressee;
        this.status = FriendRequestStatus.PENDING;
        this.createdAt = Instant.now();
    }

    public void accept() {
        respond(FriendRequestStatus.ACCEPTED);
    }

    public void reject() {
        respond(FriendRequestStatus.REJECTED);
    }

    public void cancel() {
        respond(FriendRequestStatus.CANCELED);
    }

    public boolean isPending() {
        return status == FriendRequestStatus.PENDING;
    }

    /** 이미 처리된 요청을 다시 처리하지 않는다 — API 에서는 409 로 바꿔 내보낸다. */
    private void respond(FriendRequestStatus next) {
        if (status != FriendRequestStatus.PENDING) {
            throw new IllegalStateException("이미 처리된 친구 요청입니다.");
        }
        this.status = next;
        this.respondedAt = Instant.now();
    }
}
