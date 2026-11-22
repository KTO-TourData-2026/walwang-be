package com.server.walwang_be.entity;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.util.UUID;

/**
 * PassportLike의 복합 키.
 * 필드 이름이 PassportLike의 @Id 필드와 하나씩 맞아야 한다(passport, user).
 */
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@EqualsAndHashCode
public class PassportLikeId implements Serializable {

    private UUID passport;
    private UUID user;
}
