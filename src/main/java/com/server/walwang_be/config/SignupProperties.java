package com.server.walwang_be.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * application.yaml 의 signup.* 설정.
 *
 * signup:
 *   email-closes-at: ${EMAIL_SIGNUP_CLOSES_AT:2026-12-24T00:00:00+09:00}
 *
 * 이 시각부터 이메일 신규 가입이 막힌다(410). 약관 4조 2항(12-24판)이 "회원가입은 카카오 계정으로"이므로
 * 시행일 0시(KST)가 기본값이다. 값을 비워 두면 기본값을 쓴다 — 운영 설정에 이 줄이 없어도 시행일에 맞춰 닫힌다.
 *
 * 개발 서버에서 410을 미리 확인하려면 지난 시각을 넣는다(예: 2026-11-01T00:00:00+09:00).
 * 운영에서 이 값을 시행일보다 늦추면 처리방침과 실제 가입 방식이 어긋난다.
 */
@ConfigurationProperties(prefix = "signup")
public record SignupProperties(
        String emailClosesAt
) {
    public static final String DEFAULT_EMAIL_CLOSES_AT = "2026-12-24T00:00:00+09:00";

    public String emailClosesAtOrDefault() {
        return emailClosesAt == null || emailClosesAt.isBlank() ? DEFAULT_EMAIL_CLOSES_AT : emailClosesAt;
    }
}
