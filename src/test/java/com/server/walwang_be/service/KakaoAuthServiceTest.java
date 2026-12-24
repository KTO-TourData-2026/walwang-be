package com.server.walwang_be.service;

import com.server.walwang_be.client.KakaoClient;
import com.server.walwang_be.config.KakaoProperties;
import com.server.walwang_be.dto.AgreementRequest;
import com.server.walwang_be.dto.KakaoSignUpRequest;
import com.server.walwang_be.dto.TokenResponse;
import com.server.walwang_be.entity.SocialProvider;
import com.server.walwang_be.entity.TermCode;
import com.server.walwang_be.entity.User;
import com.server.walwang_be.entity.UserSocialAccount;
import com.server.walwang_be.repo.KakaoSignupTokenRepository;
import com.server.walwang_be.repo.UserAgreementRepository;
import com.server.walwang_be.repo.UserRepository;
import com.server.walwang_be.repo.UserSocialAccountRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * 카카오 로그인·가입 (KAN-33). 카카오 API 는 목이다 — 카카오 앱 초대(KAN-32) 전에도 돈다.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class KakaoAuthServiceTest {

    private static final String APP_ID = "1234567";
    private static final String TOKEN = "kakao-access-token";
    private static final long KAKAO_ID = 4000000001L;
    private static final String UID = String.valueOf(KAKAO_ID);
    private static final UUID USER_ID = UUID.fromString("33333333-3333-3333-3333-333333333333");

    @Mock KakaoClient kakaoClient;
    @Mock EmailSignupPolicy signupPolicy;
    @Mock UserRepository userRepository;
    @Mock UserSocialAccountRepository socialAccountRepository;
    @Mock UserAgreementRepository userAgreementRepository;
    @Mock WithdrawnEmailService withdrawnEmailService;
    @Mock KakaoSignupTokenRepository signupTokenRepository;
    @Mock UserService userService;
    @Mock TransactionTemplate transactionTemplate;

    KakaoAuthService service;

    @BeforeEach
    void setUp() {
        service = newService(new KakaoProperties(APP_ID, null, null, null));
        // 트랜잭션 템플릿은 콜백을 그 자리에서 돌린다
        given(transactionTemplate.execute(any())).willAnswer(inv ->
                inv.<TransactionCallback<?>>getArgument(0).doInTransaction(null));
        given(userService.issueTokens(any())).willReturn(new TokenResponse("access", "refresh"));
        given(kakaoClient.tokenInfo(TOKEN)).willReturn(new KakaoClient.TokenInfo(KAKAO_ID, Long.parseLong(APP_ID)));
        given(kakaoClient.me(TOKEN)).willReturn(new KakaoClient.KakaoUser(KAKAO_ID, null, false, false));
    }

    // ── 열리기 전 ──────────────────────────────────────

    @Test
    void 시행일_전에는_카카오를_부르지도_않고_막는다() {
        willThrow(new EmailSignupPolicy.KakaoNotOpenException("x")).given(signupPolicy).requireKakaoOpen();

        assertThatThrownBy(() -> service.login(TOKEN))
                .isInstanceOf(EmailSignupPolicy.KakaoNotOpenException.class);

        verifyNoInteractions(kakaoClient, signupTokenRepository, userRepository);
    }

    // ── 토큰 확인 ──────────────────────────────────────

    @Test
    void 앱_ID_가_설정되지_않았으면_503() {
        service = newService(new KakaoProperties(null, null, null, null));

        assertThatThrownBy(() -> service.login(TOKEN))
                .isInstanceOf(KakaoClient.UnavailableException.class);
        verifyNoInteractions(kakaoClient);
    }

    @Test
    void 다른_앱에서_발급된_토큰은_401() {
        given(kakaoClient.tokenInfo(TOKEN)).willReturn(new KakaoClient.TokenInfo(KAKAO_ID, 999L));

        assertThatThrownBy(() -> service.login(TOKEN))
                .isInstanceOf(KakaoClient.InvalidTokenException.class);
        verify(kakaoClient, never()).me(anyString());
    }

    // ── 로그인 ─────────────────────────────────────────

    @Test
    void 연결된_회원이면_로그인() {
        User kakaoUser = user(null, null);
        given(socialAccountRepository.findByProviderAndProviderUserId(SocialProvider.KAKAO, UID))
                .willReturn(Optional.of(account(kakaoUser)));

        KakaoAuthService.LoginOutcome outcome = service.login(TOKEN);

        assertThat(outcome.tokens()).isNotNull();
        assertThat(outcome.signupToken()).isNull();
        verify(userService).issueTokens(USER_ID);
    }

    @Test
    void 카카오_전용_회원은_로그인할_때마다_이메일을_최신으로_맞춘다() {
        User kakaoUser = user("old@kakao.com", null);
        given(socialAccountRepository.findByProviderAndProviderUserId(SocialProvider.KAKAO, UID))
                .willReturn(Optional.of(account(kakaoUser)));
        given(kakaoClient.me(TOKEN)).willReturn(new KakaoClient.KakaoUser(KAKAO_ID, "New@Kakao.com", true, true));

        service.login(TOKEN);

        assertThat(kakaoUser.getEmail()).isEqualTo("new@kakao.com");
    }

    @Test
    void 카카오가_이메일을_더_주지_않으면_지운다() {
        User kakaoUser = user("old@kakao.com", null);
        given(socialAccountRepository.findByProviderAndProviderUserId(SocialProvider.KAKAO, UID))
                .willReturn(Optional.of(account(kakaoUser)));

        service.login(TOKEN);

        assertThat(kakaoUser.getEmail()).isNull();
    }

    @Test
    void 카카오를_연동한_이메일_회원의_이메일은_건드리지_않는다() {
        User emailMember = user("me@example.com", "hash");
        given(socialAccountRepository.findByProviderAndProviderUserId(SocialProvider.KAKAO, UID))
                .willReturn(Optional.of(account(emailMember)));
        given(kakaoClient.me(TOKEN)).willReturn(new KakaoClient.KakaoUser(KAKAO_ID, "other@kakao.com", true, true));

        service.login(TOKEN);

        assertThat(emailMember.getEmail()).isEqualTo("me@example.com");
    }

    // ── 처음 보는 계정 ─────────────────────────────────

    @Test
    void 처음이면_signupToken_을_준다_인증되지_않은_이메일은_맡기지_않는다() {
        given(kakaoClient.me(TOKEN)).willReturn(new KakaoClient.KakaoUser(KAKAO_ID, "x@kakao.com", true, false));
        given(signupTokenRepository.issue(UID, null)).willReturn("signup-token");

        KakaoAuthService.LoginOutcome outcome = service.login(TOKEN);

        assertThat(outcome.signupToken()).isEqualTo("signup-token");
        assertThat(outcome.tokens()).isNull();
        verify(userService, never()).issueTokens(any());
    }

    @Test
    void 같은_이메일의_이메일_회원이_있으면_자동으로_잇지_않고_409() {
        given(kakaoClient.me(TOKEN)).willReturn(new KakaoClient.KakaoUser(KAKAO_ID, "me@example.com", true, true));
        given(userRepository.findAllByEmailIgnoreCase("me@example.com")).willReturn(List.of(user("me@example.com", "hash")));

        assertThatThrownBy(() -> service.login(TOKEN))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage(KakaoAuthService.EMAIL_ACCOUNT_EXISTS);
        verifyNoInteractions(signupTokenRepository);
    }

    @Test
    void 해지_이력이_있는_카카오_계정은_가입할_수_없다() {
        given(withdrawnEmailService.blocked(KakaoAuthService.withdrawnKey(UID))).willReturn(true);

        assertThatThrownBy(() -> service.login(TOKEN))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage(KakaoAuthService.UNAVAILABLE_ACCOUNT);
    }

    // ── 가입 ───────────────────────────────────────────

    @Test
    void 가입하면_비밀번호_없는_회원과_카카오_연결을_만들고_토큰을_지운다() {
        given(signupTokenRepository.find("signup-token"))
                .willReturn(Optional.of(new KakaoSignupTokenRepository.Ticket(UID, "me@kakao.com")));
        given(userRepository.save(any(User.class))).willAnswer(inv -> {
            User saved = inv.getArgument(0);
            ReflectionTestUtils.setField(saved, "userId", USER_ID);
            return saved;
        });

        TokenResponse tokens = service.signUp(signUpRequest());

        ArgumentCaptor<User> user = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(user.capture());
        assertThat(user.getValue().hasPassword()).isFalse();
        assertThat(user.getValue().getEmail()).isEqualTo("me@kakao.com");
        ArgumentCaptor<UserSocialAccount> social = ArgumentCaptor.forClass(UserSocialAccount.class);
        verify(socialAccountRepository).save(social.capture());
        assertThat(social.getValue().getProviderUserId()).isEqualTo(UID);
        verify(signupTokenRepository).delete("signup-token");
        assertThat(tokens.refreshToken()).isEqualTo("refresh");
    }

    @Test
    void signupToken_이_만료됐으면_403() {
        given(signupTokenRepository.find("signup-token")).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.signUp(signUpRequest()))
                .isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(userRepository);
    }

    @Test
    void 약관을_다_동의하지_않으면_400() {
        given(signupTokenRepository.find("signup-token"))
                .willReturn(Optional.of(new KakaoSignupTokenRepository.Ticket(UID, null)));

        assertThatThrownBy(() -> service.signUp(new KakaoSignUpRequest("signup-token", "멍멍",
                List.of(new AgreementRequest(TermCode.TERMS_OF_SERVICE, true)))))
                .isInstanceOf(IllegalArgumentException.class);
        verify(userRepository, never()).save(any());
    }

    @Test
    void 두_번_눌러_unique_에_걸리면_409_로_바꾸고_토큰은_남긴다() {
        given(signupTokenRepository.find("signup-token"))
                .willReturn(Optional.of(new KakaoSignupTokenRepository.Ticket(UID, null)));
        willThrow(new DataIntegrityViolationException("dup")).given(transactionTemplate).execute(any());

        assertThatThrownBy(() -> service.signUp(signUpRequest()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage(KakaoAuthService.ALREADY_SIGNED_UP);
        verify(signupTokenRepository, never()).delete(anyString());
        verify(userService, never()).issueTokens(any());
    }

    @Test
    void 그새_이메일을_누가_가져갔으면_이메일_없이_가입시킨다() {
        given(signupTokenRepository.find("signup-token"))
                .willReturn(Optional.of(new KakaoSignupTokenRepository.Ticket(UID, "me@kakao.com")));
        given(userRepository.existsByEmailIgnoreCase("me@kakao.com")).willReturn(true);
        given(userRepository.save(any(User.class))).willAnswer(inv -> inv.getArgument(0));

        service.signUp(signUpRequest());

        ArgumentCaptor<User> user = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(user.capture());
        assertThat(user.getValue().getEmail()).isNull();
    }

    private KakaoAuthService newService(KakaoProperties properties) {
        return new KakaoAuthService(kakaoClient, properties, signupPolicy, userRepository, socialAccountRepository,
                userAgreementRepository, withdrawnEmailService, signupTokenRepository, userService, transactionTemplate);
    }

    private static KakaoSignUpRequest signUpRequest() {
        List<AgreementRequest> agreements = Arrays.stream(TermCode.values())
                .map(code -> new AgreementRequest(code, true))
                .toList();
        return new KakaoSignUpRequest("signup-token", "멍멍", agreements);
    }

    private static User user(String email, String passwordHash) {
        User user = User.builder().email(email).password(passwordHash).nickname("멍멍").build();
        ReflectionTestUtils.setField(user, "userId", USER_ID);
        return user;
    }

    private static UserSocialAccount account(User user) {
        return UserSocialAccount.builder().user(user).provider(SocialProvider.KAKAO).providerUserId(UID).build();
    }
}
