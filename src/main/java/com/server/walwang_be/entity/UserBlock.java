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
 * 차단. 행은 한 방향(blocker → blocked)으로만 저장하지만 효과는 양방향이다 —
 * 서로의 프로필·여권·댓글이 404 로 보인다. 그래서 확인할 때는 두 방향을 모두 본다
 * (blocked_id 인덱스가 그 반대 방향 조회용이다).
 *
 * 차단하면 친구 관계와 대기 중인 요청을 함께 지운다(서비스 책임).
 * 어느 쪽이든 탈퇴하면 DB 가 함께 지운다(ON DELETE CASCADE).
 */
@Entity
@Table(name = "user_blocks")
@IdClass(UserBlockId.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class UserBlock {

    @Id
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "blocker_id", nullable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    private User blocker;

    @Id
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "blocked_id", nullable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    private User blocked;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Builder
    private UserBlock(User blocker, User blocked) {
        this.blocker = blocker;
        this.blocked = blocked;
        this.createdAt = Instant.now();
    }
}
