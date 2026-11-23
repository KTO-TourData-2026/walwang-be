package com.server.walwang_be.service;

import com.server.walwang_be.config.SignupProperties;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 이메일 신규 가입 종료 시각 (KAN-36). 약관 12-22판 4조 2항의 시행 시각과 맞아야 한다.
 */
class EmailSignupPolicyTest {

    @Test
    void 기본값은_약관_시행일_0시_KST다() {
        EmailSignupPolicy policy = new EmailSignupPolicy(new SignupProperties(null), clockAt("2026-11-23T00:00:00Z"));

        assertThat(policy.closesAt()).isEqualTo(Instant.parse("2026-12-21T15:00:00Z"));
    }

    @Test
    void 시행_직전까지는_열려_있고_시행_시각부터_닫힌다() {
        assertThat(policyAt("2026-12-21T14:59:59Z").isClosed()).isFalse();
        assertThat(policyAt("2026-12-21T15:00:00Z").isClosed()).isTrue();
        assertThat(policyAt("2027-01-01T00:00:00Z").isClosed()).isTrue();
    }

    @Test
    void 닫혀_있으면_410_예외() {
        assertThatThrownBy(() -> policyAt("2026-12-22T09:00:00Z").requireOpen())
                .isInstanceOf(EmailSignupPolicy.SignupClosedException.class)
                .hasMessage(EmailSignupPolicy.CLOSED_MESSAGE);
    }

    @Test
    void 카카오는_이메일이_닫히는_바로_그_시각에_열린다() {
        EmailSignupPolicy before = policyAt("2026-12-21T14:59:59Z");
        EmailSignupPolicy at = policyAt("2026-12-21T15:00:00Z");

        assertThat(before.isKakaoOpen()).isFalse();
        assertThatThrownBy(before::requireKakaoOpen)
                .isInstanceOf(EmailSignupPolicy.KakaoNotOpenException.class);
        assertThat(at.isKakaoOpen()).isTrue();
        // 이메일이 닫힌 상태 = 카카오가 열린 상태. 둘 다 막혀 가입할 길이 없는 순간이 없다
        assertThat(before.isClosed()).isFalse();
        assertThat(at.isClosed()).isTrue();
    }

    @Test
    void 비밀번호_재설정도_같은_시각에_열린다() {
        assertThatThrownBy(() -> policyAt("2026-12-21T14:59:59Z").requirePasswordResetOpen())
                .isInstanceOf(EmailSignupPolicy.PasswordResetNotOpenException.class);
        policyAt("2026-12-21T15:00:00Z").requirePasswordResetOpen();
    }

    @Test
    void 설정값으로_시각을_바꿀_수_있다() {
        EmailSignupPolicy policy = new EmailSignupPolicy(
                new SignupProperties("2026-11-01T00:00:00+09:00"), clockAt("2026-11-23T00:00:00Z"));

        assertThat(policy.isClosed()).isTrue();
    }

    @Test
    void 형식이_틀리면_앱이_뜨지_않는다() {
        assertThatThrownBy(() -> new EmailSignupPolicy(
                new SignupProperties("2026-12-22"), clockAt("2026-11-23T00:00:00Z")))
                .isInstanceOf(IllegalStateException.class);
    }

    private static EmailSignupPolicy policyAt(String now) {
        return new EmailSignupPolicy(new SignupProperties(null), clockAt(now));
    }

    private static Clock clockAt(String instant) {
        return Clock.fixed(Instant.parse(instant), ZoneOffset.UTC);
    }
}
