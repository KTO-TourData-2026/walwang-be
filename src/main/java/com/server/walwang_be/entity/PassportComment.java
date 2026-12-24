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
 * 도장 댓글(200자). 그 도장을 볼 수 있는 사람만 읽고 쓴다 — 공개 범위 판단은 서비스가 한다.
 *
 * 삭제는 작성자 또는 도장 주인이 한다. 행을 실제로 지운다.
 *
 * 신고·블라인드는 리뷰와 같은 방식이다(Review.blind 참고). 자동 블라인드는 없고,
 * 임시조치 30일도 자동으로 지우지 않는다 — 경과일만 보고 사람이 판단한다.
 *
 * 도장(리뷰 삭제)·작성자(탈퇴)가 지워지면 DB 가 함께 지운다(ON DELETE CASCADE).
 * 탈퇴 시 "내 도장에 달린 남의 댓글"도 도장이 지워지면서 함께 사라진다.
 */
@Entity
@Table(name = "passport_comments")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PassportComment {

    public static final int CONTENT_MAX_LENGTH = 200;

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "comment_id")
    private UUID commentId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "passport_id", nullable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    private Passport passport;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "author_id", nullable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    private User author;

    @Column(nullable = false, length = CONTENT_MAX_LENGTH)
    private String content;

    /** 노출 상태. 관리자 콘솔에서만 바뀐다. 읽는 쪽은 NORMAL 만 보여야 한다. */
    @Enumerated(EnumType.STRING)
    @Column(name = "blind_status", nullable = false, length = 20)
    private BlindStatus blindStatus;

    /** 가린 시각. 임시조치 30일 경과를 세는 기준이다. 정상 상태면 비어 있다. */
    @Column(name = "blinded_at")
    private Instant blindedAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Builder
    private PassportComment(Passport passport, User author, String content) {
        this.passport = passport;
        this.author = author;
        this.content = content;
        this.blindStatus = BlindStatus.NORMAL;
        this.createdAt = Instant.now();
    }

    /** 임시조치. 이미 가려진 댓글에 다시 걸면 30일 기한이 밀리므로 막는다. */
    public void blind() {
        if (blindStatus == BlindStatus.BLINDED) {
            throw new IllegalStateException("이미 블라인드된 댓글입니다.");
        }
        this.blindStatus = BlindStatus.BLINDED;
        this.blindedAt = Instant.now();
    }

    /** 임시조치 해제. */
    public void unblind() {
        if (blindStatus != BlindStatus.BLINDED) {
            throw new IllegalStateException("블라인드 상태가 아닌 댓글입니다.");
        }
        this.blindStatus = BlindStatus.NORMAL;
        this.blindedAt = null;
    }
}
