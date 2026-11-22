package com.server.walwang_be.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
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

/**
 * 도장 좋아요.
 *
 * (passport_id, user_id)가 PK라 한 사람이 두 번 누르는 일이 구조적으로 막힌다 —
 * 좋아요 API 가 멱등이어야 하는 이유이기도 하다.
 *
 * 화면에는 개수와 내가 눌렀는지만 보인다. 누가 눌렀는지 목록은 내보내지 않는다.
 *
 * 도장(리뷰 삭제)·누른 사람(탈퇴)이 지워지면 DB 가 함께 지운다(ON DELETE CASCADE).
 */
@Entity
@Table(name = "passport_likes")
@IdClass(PassportLikeId.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PassportLike {

    @Id
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "passport_id", nullable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    private Passport passport;

    @Id
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    private User user;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Builder
    private PassportLike(Passport passport, User user) {
        this.passport = passport;
        this.user = user;
        this.createdAt = Instant.now();
    }
}
