package com.server.walwang_be.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * POST /user/oauth/kakao/signUp.
 * 이메일·비밀번호는 받지 않는다. 약관은 이메일 가입과 같이 전부(AGE_14 포함) 동의해야 한다.
 */
public record KakaoSignUpRequest(
        /** POST /user/oauth/kakao 가 SIGNUP_REQUIRED 와 함께 준 토큰. 10분. */
        @NotBlank @Size(max = 64) String signupToken,
        @NotBlank @Size(max = 30) String nickname,
        @NotEmpty @Valid List<AgreementRequest> agreements
) {
}
