package com.server.walwang_be.dto;

import com.server.walwang_be.entity.LoginType;
import com.server.walwang_be.entity.ProfileVisibility;
import com.server.walwang_be.entity.User;

import java.util.UUID;

/**
 * 마이 화면에 쓰는 내 정보 (GET /user/me).
 *
 * 개수는 목록 API로 알 수 없어 따로 센다 — 리뷰도 여권도 페이징이라
 * 응답만 봐서는 전체가 몇 개인지 알 수 없다.
 *
 * 본인에게만 나가는 응답이라 friendCode·email 을 그대로 담는다.
 * 카카오 전용 회원은 email 이 null 이다.
 */
public record UserProfileResponse(
        UUID userId,
        String email,
        String nickname,
        int reviewCount,
        /** 모은 도장 수. */
        int stampCount,
        int savedStoreCount,
        /** 가입 방식. 카카오를 연동한 이메일 회원도 EMAIL 이다. */
        LoginType loginType,
        ProfileVisibility profileVisibility,
        int friendCount,
        /**
         * 받은 요청함을 마지막으로 본 뒤 들어온 대기 중 친구 요청이 있는지 (KAN-165).
         * 받은 요청함(GET /friends/requests?box=received)을 열면 false 가 된다.
         */
        boolean hasUnreadFriendRequest,
        /** 없으면 null — 앱이 기본 이미지를 보인다. */
        String profileImageUrl,
        String friendCode,
        /** 카카오 계정이 연결돼 있는지. 카카오 전용 회원은 항상 true. */
        boolean kakaoLinked
) {
    public static UserProfileResponse of(User user, long reviewCount, long stampCount, long savedStoreCount,
                                         long friendCount, boolean hasUnreadFriendRequest,
                                         boolean kakaoLinked) {
        return new UserProfileResponse(
                user.getUserId(),
                user.getEmail(),
                user.getNickname(),
                (int) reviewCount,
                (int) stampCount,
                (int) savedStoreCount,
                user.loginType(),
                user.getProfileVisibility(),
                (int) friendCount,
                hasUnreadFriendRequest,
                user.getProfileImageUrl(),
                user.getFriendCode(),
                kakaoLinked);
    }
}
