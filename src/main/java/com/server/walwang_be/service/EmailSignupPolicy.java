package com.server.walwang_be.service;

import com.server.walwang_be.config.SignupProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;

/**
 * 가입 방식 전환 시각 — 이메일 신규 가입 종료(KAN-36)와 카카오 로그인·가입 시작(KAN-33).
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
 * 카카오는 같은 시각에 열린다. 카카오 회원번호는 12-22판 처리방침·동의서에 처음 들어가는 항목이라
 * 그 전에 받으면 처리방침에 없는 정보를 수집하게 된다. 코드가 시행일보다 먼저 배포되더라도
 * 카카오 API 는 이 시각 전까지 404로 닫혀 있다. 이메일이 닫히는 순간과 카카오가 열리는 순간이
 * 한 값이라 그 사이에 가입할 길이 없어지는 공백도 생기지 않는다.
 *
 * 시각 형식이 틀리면 앱이 뜨지 않는다 — 조용히 기본값으로 떨어지면 잘못 넣은 값을 알아챌 수 없다.
 */
@Component
public class EmailSignupPolicy {

    static final String CLOSED_MESSAGE = "이메일 회원가입이 종료되었습니다. 카카오 계정으로 가입해 주세요.";
    static final String KAKAO_NOT_OPEN_MESSAGE = "카카오 로그인은 아직 이용할 수 없습니다.";
    static final String PASSWORD_RESET_NOT_OPEN_MESSAGE = "비밀번호 재설정은 아직 이용할 수 없습니다.";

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

    /** 카카오 로그인·가입이 열려 있는지. 이메일 가입이 닫히는 순간 열린다. */
    public boolean isKakaoOpen() {
        return isClosed();
    }

    /** 열리기 전이면 404. 카카오 API 를 부르기도 전에 막는다 — 회원번호를 받는 것 자체가 수집이다. */
    public void requireKakaoOpen() {
        if (!isKakaoOpen()) {
            throw new KakaoNotOpenException(KAKAO_NOT_OPEN_MESSAGE);
        }
    }

    /**
     * 비밀번호 재설정(KAN-37)도 같은 시각에 열린다. 재설정 메일 발송은 12-22판 처리방침에서
     * Resend 위탁 업무에 처음 들어간다 — 지금 시행 중인 판은 "인증 메일 발송"만 맡기고 있다.
     */
    public void requirePasswordResetOpen() {
        if (!isClosed()) {
            throw new PasswordResetNotOpenException(PASSWORD_RESET_NOT_OPEN_MESSAGE);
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

    /** 아직 열지 않은 기능 → 404. */
    public static class KakaoNotOpenException extends RuntimeException {
        public KakaoNotOpenException(String message) {
            super(message);
        }
    }

    /** 아직 열지 않은 기능 → 404. */
    public static class PasswordResetNotOpenException extends RuntimeException {
        public PasswordResetNotOpenException(String message) {
            super(message);
        }
    }

    /** 종료된 기능 → 410. */
    public static class SignupClosedException extends RuntimeException {
        public SignupClosedException(String message) {
            super(message);
        }
    }
}
