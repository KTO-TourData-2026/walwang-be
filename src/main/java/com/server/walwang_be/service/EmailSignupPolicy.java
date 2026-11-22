package com.server.walwang_be.service;

import com.server.walwang_be.config.SignupProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;

/**
 * 이메일 신규 가입 종료 (KAN-36).
 *
 * 12-22판 약관 4조 2항: 회원가입은 카카오 계정으로 한다. 3항: 12/21까지 이메일로 가입한 회원은
 * 이메일·비밀번호로 계속 로그인한다. 그래서 막는 것은 "새로 가입하는 길"뿐이다.
 *   - POST /user/email-verification/send (가입 인증 메일)
 *   - POST /user/signUp
 * 로그인·비밀번호 변경은 건드리지 않는다.
 *
 * 플래그가 아니라 시각으로 둔다. 배포일과 시행일이 어긋나도 시행일 0시에 정확히 닫히고,
 * 누가 플래그를 켜는 것을 잊을 일이 없다.
 *
 * 시각 형식이 틀리면 앱이 뜨지 않는다 — 조용히 기본값으로 떨어지면 잘못 넣은 값을 알아챌 수 없다.
 */
@Component
public class EmailSignupPolicy {

    static final String CLOSED_MESSAGE = "이메일 회원가입이 종료되었습니다. 카카오 계정으로 가입해 주세요.";

    private final Instant closesAt;
    private final Clock clock;

    @Autowired
    public EmailSignupPolicy(SignupProperties properties) {
        this(properties, Clock.systemUTC());
    }

    EmailSignupPolicy(SignupProperties properties, Clock clock) {
        this.closesAt = parse(properties.emailClosesAtOrDefault());
        this.clock = clock;
    }

    /** 지금 이메일 신규 가입이 막혀 있는지. 닫히는 시각 그 순간부터 막힌다. */
    public boolean isClosed() {
        return !clock.instant().isBefore(closesAt);
    }

    /** 막혀 있으면 410. 가입 경로의 맨 앞에서 부른다 — 막힌 뒤에는 아무것도 세거나 보내지 않는다. */
    public void requireOpen() {
        if (isClosed()) {
            throw new SignupClosedException(CLOSED_MESSAGE);
        }
    }

    public Instant closesAt() {
        return closesAt;
    }

    private static Instant parse(String value) {
        try {
            return OffsetDateTime.parse(value).toInstant();
        } catch (DateTimeParseException e) {
            throw new IllegalStateException(
                    "signup.email-closes-at 형식이 잘못됐습니다. 예: 2026-12-22T00:00:00+09:00", e);
        }
    }

    /** 종료된 기능 → 410. */
    public static class SignupClosedException extends RuntimeException {
        public SignupClosedException(String message) {
            super(message);
        }
    }
}
