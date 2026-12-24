package com.server.walwang_be.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** POST /user/oauth/kakao. 앱이 카카오 SDK 로 로그인해 받은 카카오 Access Token. */
public record KakaoLoginRequest(
        @NotBlank @Size(max = 512) String kakaoAccessToken
) {
}
