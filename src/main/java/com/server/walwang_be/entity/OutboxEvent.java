package com.server.walwang_be.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.UUID;

/**
 * transactional outbox. 리뷰 저장과 같은 트랜잭션에 "도장을 만들어라"를 함께 커밋하고,
 * 릴레이가 PENDING 행을 집어 RabbitMQ 로 보낸다(아키텍처 설계 v1, 2장).
 *
 * 큐에 직접 보내지 않는 이유: 커밋은 됐는데 발행이 실패하거나, 발행은 됐는데 롤백되는
 * 틈이 생긴다. 같은 트랜잭션의 행으로 두면 둘이 함께 성공하거나 함께 실패한다.
 *
 * aggregate_id 에는 FK 를 걸지 않는다 — 대상이 지워져도 이벤트 기록은 남아 있어야
 * 무엇이 보내졌는지 추적할 수 있고, 워커는 대상이 없으면 건너뛴다.
 *
 * 재시도 횟수·마지막 오류 등은 도장 비동기 설계(11/25 AI 측정 후)가 확정되면 추가한다.
 */
@Entity
@Table(name = "outbox_events")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class OutboxEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    /** 작업 대상. STAMP 면 passport_id. */
    @Column(name = "aggregate_id", nullable = false)
    private UUID aggregateId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private OutboxEventType type;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private OutboxStatus status;

    /** 워커에 넘길 내용(JSON 문자열). 개인정보는 넣지 않고 ID·URL 만 담는다. */
    @Column(nullable = false, columnDefinition = "TEXT")
    private String payload;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    /** 큐로 보낸 시각. 보내기 전이면 비어 있다. */
    @Column(name = "sent_at")
    private Instant sentAt;

    @Builder
    private OutboxEvent(UUID aggregateId, OutboxEventType type, String payload) {
        this.aggregateId = aggregateId;
        this.type = type;
        this.payload = payload;
        this.status = OutboxStatus.PENDING;
        this.createdAt = Instant.now();
    }

    public void markSent() {
        this.status = OutboxStatus.SENT;
        this.sentAt = Instant.now();
    }

    public void markFailed() {
        this.status = OutboxStatus.FAILED;
    }
}
