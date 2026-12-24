package com.server.walwang_be.entity;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.util.UUID;

/**
 * Friendship의 복합 키.
 * 필드 이름이 Friendship의 @Id 필드와 하나씩 맞아야 한다(user, friend).
 */
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@EqualsAndHashCode
public class FriendshipId implements Serializable {

    private UUID user;
    private UUID friend;
}
