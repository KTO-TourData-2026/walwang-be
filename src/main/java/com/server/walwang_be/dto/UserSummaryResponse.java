package com.server.walwang_be.dto;

import com.server.walwang_be.entity.User;

import java.util.UUID;

/**
 * 다른 회원을 짧게 보여줄 때 (친구 요청 목록, 댓글 작성자 등).
 * 닉네임·프로필 사진은 공개 범위와 상관없이 보인다(약관 제9조 5항).
 */
public record UserSummaryResponse(UUID userId, String nickname, String profileImageUrl) {

    public static UserSummaryResponse of(User user) {
        return new UserSummaryResponse(user.getUserId(), user.getNickname(), user.getProfileImageUrl());
    }
}
