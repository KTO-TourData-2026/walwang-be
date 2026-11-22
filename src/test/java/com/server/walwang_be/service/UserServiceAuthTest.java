package com.server.walwang_be.service;

import com.server.walwang_be.dto.LoginRequest;
import com.server.walwang_be.dto.TokenResponse;
import com.server.walwang_be.dto.UserPatchRequest;
import com.server.walwang_be.entity.User;
import com.server.walwang_be.repo.LoginAttemptRepository;
import com.server.walwang_be.repo.RefreshTokenRepository;
import com.server.walwang_be.repo.TokenBlacklistRepository;
import com.server.walwang_be.repo.UserRepository;
import com.server.walwang_be.security.JwtProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * 로그인·재발급·로그아웃·회원 수정의 토큰 처리 (KAN-38).
 * Redis·DB 는 목이다 — 여기서는 어떤 순서로 무엇을 부르는지만 본다.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class UserServiceAuthTest {

    private static final String EMAIL = "dog@example.com";
    private static final String EMAIL_KEY = "e".repeat(64);
    private static final String IP = "203.0.113.10";
    private static final UUID ME = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID OTHER = UUID.fromString("22222222-2222-2222-2222-222222222222");

    @Mock
    UserRepository userRepository;
    @Mock
    RefreshTokenRepository refreshTokenRepository;
    @Mock
    TokenBlacklistRepository tokenBlacklistRepository;
    @Mock
    PasswordEncoder passwordEncoder;
    @Mock
    JwtProvider jwtProvider;
    @Mock
    EmailHasher emailHasher;
    @Mock
    LoginAttemptRepository loginAttemptRepository;

    @InjectMocks
    UserService userService;

    @BeforeEach
    void stubs() {
        given(emailHasher.hash(anyString())).willReturn(EMAIL_KEY);
        given(jwtProvider.createAccessToken(any())).willReturn("access");
    }

    // ── 로그인 ─────────────────────────────────────────

    @Test
    void 잠겨_있으면_비밀번호를_보지도_않고_429() {
        given(loginAttemptRepository.isLocked(EMAIL_KEY, IP)).willReturn(true);

        assertThatThrownBy(() -> userService.login(new LoginRequest(EMAIL, "pw"), IP))
                .isInstanceOf(UserService.TooManyLoginAttemptsException.class);

        verify(userRepository, never()).findAllByEmailIgnoreCase(anyString());
        verify(passwordEncoder, never()).matches(anyString(), anyString());
    }

    @Test
    void 대문자로_입력해도_로그인되고_실패_횟수를_지운다() {
        User user = emailUser(ME, "Dog@Example.com", "hash");
        given(userRepository.findAllByEmailIgnoreCase("DOG@example.com")).willReturn(List.of(user));
        given(passwordEncoder.matches("pw", "hash")).willReturn(true);

        TokenResponse tokens = userService.login(new LoginRequest("DOG@example.com", "pw"), IP);

        assertThat(tokens.accessToken()).isEqualTo("access");
        verify(loginAttemptRepository).clearEmailFailures(EMAIL_KEY);
        verify(loginAttemptRepository, never()).recordFailure(anyString(), anyString());
    }

    @Test
    void 비밀번호가_틀리면_401이고_실패를_센다() {
        given(userRepository.findAllByEmailIgnoreCase(EMAIL)).willReturn(List.of(emailUser(ME, EMAIL, "hash")));
        given(passwordEncoder.matches("wrong", "hash")).willReturn(false);

        assertThatThrownBy(() -> userService.login(new LoginRequest(EMAIL, "wrong"), IP))
                .isInstanceOf(BadCredentialsException.class)
                .hasMessage(UserService.LOGIN_FAILED);

        verify(loginAttemptRepository).recordFailure(EMAIL_KEY, IP);
    }

    @Test
    void 없는_주소도_같은_401_같은_횟수() {
        given(userRepository.findAllByEmailIgnoreCase(EMAIL)).willReturn(List.of());

        assertThatThrownBy(() -> userService.login(new LoginRequest(EMAIL, "pw"), IP))
                .isInstanceOf(BadCredentialsException.class)
                .hasMessage(UserService.LOGIN_FAILED);

        verify(loginAttemptRepository).recordFailure(EMAIL_KEY, IP);
    }

    @Test
    void 비밀번호_없는_카카오_회원은_이메일_로그인을_할_수_없다() {
        given(userRepository.findAllByEmailIgnoreCase(EMAIL)).willReturn(List.of(emailUser(ME, EMAIL, null)));

        assertThatThrownBy(() -> userService.login(new LoginRequest(EMAIL, "pw"), IP))
                .isInstanceOf(BadCredentialsException.class);

        verify(passwordEncoder, never()).matches(anyString(), any());
    }

    @Test
    void 대소문자만_다른_계정이_둘이면_입력과_정확히_같은_쪽만_받는다() {
        User lower = emailUser(ME, "dog@example.com", "hash-lower");
        User upper = emailUser(OTHER, "Dog@example.com", "hash-upper");
        given(userRepository.findAllByEmailIgnoreCase("Dog@example.com")).willReturn(List.of(lower, upper));
        given(passwordEncoder.matches("pw", "hash-upper")).willReturn(true);

        userService.login(new LoginRequest("Dog@example.com", "pw"), IP);

        verify(refreshTokenRepository).save(anyString(), org.mockito.ArgumentMatchers.eq(OTHER));
    }

    // ── 재발급 ─────────────────────────────────────────

    @Test
    void 회원이_사라졌으면_재발급하지_않는다() {
        given(refreshTokenRepository.findUserId("r")).willReturn(Optional.of(ME));
        given(userRepository.existsById(ME)).willReturn(false);

        assertThatThrownBy(() -> userService.reissue("r"))
                .isInstanceOf(BadCredentialsException.class);

        verify(refreshTokenRepository).delete("r");
        verify(refreshTokenRepository, never()).save(anyString(), any());
    }

    // ── 로그아웃 ───────────────────────────────────────

    @Test
    void 남의_refresh_는_지우지_않는다() {
        given(refreshTokenRepository.findUserId("theirs")).willReturn(Optional.of(OTHER));

        userService.logout(ME, null, "theirs");

        verify(refreshTokenRepository, never()).delete(anyString());
    }

    @Test
    void 내_refresh_는_지운다() {
        given(refreshTokenRepository.findUserId("mine")).willReturn(Optional.of(ME));

        userService.logout(ME, null, "mine");

        verify(refreshTokenRepository).delete("mine");
    }

    // ── 회원 수정 ──────────────────────────────────────

    @Test
    void 카카오_회원이_비밀번호를_바꾸려_하면_400() {
        given(userRepository.findById(ME)).willReturn(Optional.of(emailUser(ME, null, null)));

        assertThatThrownBy(() -> userService.updateMe(ME, null,
                new UserPatchRequest("멍멍", "old-password", "new-password", null)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 쓰던_refresh_를_보내면_폐기하고_새_쌍을_준다() {
        given(userRepository.findById(ME)).willReturn(Optional.of(emailUser(ME, EMAIL, "hash")));
        given(refreshTokenRepository.findUserId("old")).willReturn(Optional.of(ME));

        userService.updateMe(ME, null, new UserPatchRequest("멍멍", null, null, "old"));

        verify(refreshTokenRepository).delete("old");
        verify(refreshTokenRepository).save(anyString(), org.mockito.ArgumentMatchers.eq(ME));
    }

    private static User emailUser(UUID id, String email, String passwordHash) {
        User user = User.builder().email(email).password(passwordHash).nickname("멍멍").build();
        ReflectionTestUtils.setField(user, "userId", id);
        return user;
    }
}
