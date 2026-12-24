package com.server.walwang_be.dto;

/**
 * POST /user/oauth/kakao 응답 본문.
 *
 * LOGIN           → refreshToken 이 있고 Access Token 은 Authorization 헤더로 나간다. signupToken 은 null.
 * SIGNUP_REQUIRED → signupToken 만 있다. 앱은 닉네임·약관 동의 화면으로 가서 /user/oauth/kakao/signUp 을 부른다.
 */
public record KakaoLoginResponse(
        Result result,
        String refreshToken,
        String signupToken
) {
    public enum Result {
        LOGIN,
        SIGNUP_REQUIRED
    }

    public static KakaoLoginResponse login(String refreshToken) {
        return new KakaoLoginResponse(Result.LOGIN, refreshToken, null);
    }

    public static KakaoLoginResponse signupRequired(String signupToken) {
        return new KakaoLoginResponse(Result.SIGNUP_REQUIRED, null, signupToken);
    }
}
