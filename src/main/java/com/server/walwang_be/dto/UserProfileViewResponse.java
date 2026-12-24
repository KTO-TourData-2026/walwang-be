package com.server.walwang_be.dto;

import com.server.walwang_be.entity.FriendRelation;

import java.util.UUID;

/**
 * 작성자 프로필 (GET /users/{userId}, KAN-42).
 * reviewCount·stampCount 는 공개 범위와 상관없이 준다(약관 제9조 5항). canView 는 여권·일기를 볼 수 있는지만 뜻한다.
 * friendRequestId 는 relation 이 REQUESTED·RECEIVED 일 때만 있다 — 앱이 취소·수락 버튼에 쓴다.
 */
public record UserProfileViewResponse(
        UUID userId,
        String nickname,
        String profileImageUrl,
        FriendRelation relation,
        boolean canView,
        long reviewCount,
        long stampCount,
        UUID friendRequestId
) {
}
