package com.server.walwang_be.dto;

import com.server.walwang_be.entity.FriendRelation;
import com.server.walwang_be.entity.User;

import java.util.UUID;

/** GET /users/by-friend-code/{friendCode}. */
public record FriendCodeLookupResponse(UUID userId, String nickname, String profileImageUrl,
                                       FriendRelation relation) {

    public static FriendCodeLookupResponse of(User user, FriendRelation relation) {
        return new FriendCodeLookupResponse(user.getUserId(), user.getNickname(), user.getProfileImageUrl(),
                relation);
    }
}
