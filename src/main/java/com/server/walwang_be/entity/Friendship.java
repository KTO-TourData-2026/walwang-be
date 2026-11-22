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
 * 친구 관계. 양방향 2행으로 저장한다 — (A, B)와 (B, A).
 *
 * 한 줄로 두면 "내 친구 목록"이 user_id 와 friend_id 양쪽을 OR 로 뒤져야 한다.
 * 2행이면 PK 앞부분(user_id)만으로 끝난다. 대신 만들고 지울 때 반드시 두 행을 함께 다룬다.
 *
 * 어느 쪽이든 탈퇴하면 DB 가 함께 지운다(ON DELETE CASCADE).
 */
@Entity
@Table(name = "friendships")
@IdClass(FriendshipId.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Friendship {

    @Id
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    private User user;

    @Id
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "friend_id", nullable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    private User friend;

    /** 친구가 된 시각. 두 행에 같은 값을 넣는다(친구 목록의 friendsSince). */
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Builder
    private Friendship(User user, User friend, Instant createdAt) {
        this.user = user;
        this.friend = friend;
        this.createdAt = createdAt != null ? createdAt : Instant.now();
    }
}
