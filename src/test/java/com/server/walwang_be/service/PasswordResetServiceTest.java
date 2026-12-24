package com.server.walwang_be.service;

import com.server.walwang_be.client.EmailSender;
import com.server.walwang_be.entity.User;
import com.server.walwang_be.repo.LoginAttemptRepository;
import com.server.walwang_be.repo.PasswordResetRepository;
import com.server.walwang_be.repo.RefreshTokenRepository;
import com.server.walwang_be.repo.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * 비밀번호 재설정 (KAN-37). 메일은 같은 스레드에서 바로 실행되는 executor 로 바꿔 끼운다.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PasswordResetServiceTest {

    private static final String EMAIL = "dog@example.com";
    private static final String HASH = "h".repeat(64);
    private static final String IP = "203.0.113.10";
    private static final UUID USER_ID = UUID.fromString("44444444-4444-4444-4444-444444444444");

    @Mock EmailSignupPolicy signupPolicy;
    @Mock UserRepository userRepository;
    @Mock EmailHasher emailHasher;
    @Mock PasswordResetRepository resetRepository;
    @Mock EmailSender emailSender;
    @Mock PasswordEncoder passwordEncoder;
    @Mock RefreshTokenRepository refreshTokenRepository;
    @Mock LoginAttemptRepository loginAttemptRepository;

    PasswordResetService service;

    @BeforeEach
    void setUp() {
        service = new PasswordResetService(signupPolicy, userRepository, emailHasher, resetRepository,
                emailSender, Runnable::run, passwordEncoder, refreshTokenRepository, loginAttemptRepository);
        given(emailHasher.hash(anyString())).willReturn(HASH);
        given(resetRepository.tryStartCooldown(HASH)).willReturn(true);
        given(resetRepository.countRequest(HASH)).willReturn(1L);
        given(resetRepository.countIpRequest(IP)).willReturn(1L);
    }

    // ── 열리기 전 ──────────────────────────────────────

    @Test
    void 시행일_전에는_아무것도_세거나_보내지_않고_막는다() {
        willThrow(new EmailSignupPolicy.PasswordResetNotOpenException("x"))
                .given(signupPolicy).requirePasswordResetOpen();

        assertThatThrownBy(() -> service.sendCode(EMAIL, IP))
                .isInstanceOf(EmailSignupPolicy.PasswordResetNotOpenException.class);
        verifyNoInteractions(resetRepository, emailSender, userRepository);
    }

    // ── 코드 요청 ──────────────────────────────────────

    @Test
    void 이메일_회원이면_코드를_저장하고_메일을_보낸다() {
        given(userRepository.findAllByEmailIgnoreCase(EMAIL)).willReturn(List.of(user(EMAIL, "hash")));

        service.sendCode(EMAIL, IP);

        verify(resetRepository).saveCode(org.mockito.ArgumentMatchers.eq(HASH), anyString());
        verify(emailSender).sendPasswordResetCode(org.mockito.ArgumentMatchers.eq(EMAIL), anyString());
    }

    @Test
    void 없는_주소도_예외_없이_끝나고_메일은_보내지_않는다() {
        given(userRepository.findAllByEmailIgnoreCase(EMAIL)).willReturn(List.of());

        service.sendCode(EMAIL, IP);

        verify(resetRepository, never()).saveCode(anyString(), anyString());
        verifyNoInteractions(emailSender);
    }

    @Test
    void 카카오_전용_회원의_주소면_보내지_않는다() {
        given(userRepository.findAllByEmailIgnoreCase(EMAIL)).willReturn(List.of(user(EMAIL, null)));

        service.sendCode(EMAIL, IP);

        verifyNoInteractions(emailSender);
    }

    @Test
    void 횟수_제한은_가입_여부를_보기_전에_센다() {
        given(resetRepository.tryStartCooldown(HASH)).willReturn(false);

        assertThatThrownBy(() -> service.sendCode(EMAIL, IP))
                .isInstanceOf(EmailVerificationService.TooManyRequestsException.class);
        verify(userRepository, never()).findAllByEmailIgnoreCase(anyString());
    }

    @Test
    void 발송에_실패하면_코드와_쿨다운을_거둔다() {
        given(userRepository.findAllByEmailIgnoreCase(EMAIL)).willReturn(List.of(user(EMAIL, "hash")));
        willThrow(new EmailSender.MailUnavailableException("x", null))
                .given(emailSender).sendPasswordResetCode(anyString(), anyString());

        service.sendCode(EMAIL, IP);   // 응답은 이미 나간 뒤라 예외가 밖으로 나오지 않는다

        verify(resetRepository).deleteCode(HASH);
        verify(resetRepository).clearCooldown(HASH);
    }

    @Test
    void 메일_대기열이_가득_차도_조용히_버리지_않고_코드와_쿨다운을_거둔다() {
        service = new PasswordResetService(signupPolicy, userRepository, emailHasher, resetRepository, emailSender,
                task -> { throw new java.util.concurrent.RejectedExecutionException("full"); },
                passwordEncoder, refreshTokenRepository, loginAttemptRepository);
        given(userRepository.findAllByEmailIgnoreCase(EMAIL)).willReturn(List.of(user(EMAIL, "hash")));

        service.sendCode(EMAIL, IP);   // 응답은 똑같이 정상 종료

        verify(resetRepository).deleteCode(HASH);
        verify(resetRepository).clearCooldown(HASH);
        verifyNoInteractions(emailSender);
    }

    // ── 코드 확인 ──────────────────────────────────────

    @Test
    void 코드가_맞으면_비밀번호를_바꾸고_모든_refresh_와_로그인_잠금을_지운다() {
        User user = user(EMAIL, "old-hash");
        given(resetRepository.findCode(HASH)).willReturn(Optional.of("123456"));
        given(resetRepository.countAttempt(HASH)).willReturn(1L);
        given(userRepository.findAllByEmailIgnoreCase(EMAIL)).willReturn(List.of(user));
        given(passwordEncoder.encode("new-password")).willReturn("new-hash");

        service.confirm(EMAIL, "123456", "new-password");

        assertThat(user.getPassword()).isEqualTo("new-hash");
        verify(resetRepository).deleteCode(HASH);
        verify(refreshTokenRepository).deleteAllByUserId(USER_ID);
        verify(loginAttemptRepository).clearEmailFailures(HASH);
    }

    @Test
    void 코드가_틀리면_400이고_비밀번호는_그대로() {
        User user = user(EMAIL, "old-hash");
        given(resetRepository.findCode(HASH)).willReturn(Optional.of("123456"));
        given(resetRepository.countAttempt(HASH)).willReturn(1L);
        given(userRepository.findAllByEmailIgnoreCase(EMAIL)).willReturn(List.of(user));

        assertThatThrownBy(() -> service.confirm(EMAIL, "000000", "new-password"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("남은 시도 4회");
        assertThat(user.getPassword()).isEqualTo("old-hash");
    }

    @Test
    void 다섯_번째도_틀리면_코드를_버린다() {
        given(resetRepository.findCode(HASH)).willReturn(Optional.of("123456"));
        given(resetRepository.countAttempt(HASH)).willReturn(5L);

        assertThatThrownBy(() -> service.confirm(EMAIL, "000000", "new-password"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage(PasswordResetService.TOO_MANY_ATTEMPTS);
        verify(resetRepository).deleteCode(HASH);
    }

    @Test
    void 코드가_없으면_400() {
        given(resetRepository.findCode(HASH)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.confirm(EMAIL, "123456", "new-password"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage(PasswordResetService.CODE_EXPIRED);
        verify(resetRepository, never()).countAttempt(anyString());
    }

    private static User user(String email, String passwordHash) {
        User user = User.builder().email(email).password(passwordHash).nickname("멍멍").build();
        ReflectionTestUtils.setField(user, "userId", USER_ID);
        return user;
    }
}
