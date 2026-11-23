package com.server.walwang_be.service;

import com.server.walwang_be.client.KakaoClient;
import com.server.walwang_be.config.KakaoProperties;
import com.server.walwang_be.entity.SocialProvider;
import com.server.walwang_be.entity.User;
import com.server.walwang_be.entity.UserSocialAccount;
import com.server.walwang_be.entity.WithdrawalReason;
import com.server.walwang_be.repo.UserRepository;
import com.server.walwang_be.repo.UserSocialAccountRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.RejectedExecutionException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * 카카오 연동·해제(KAN-34)와 연결 끊기 웹훅(KAN-35). 카카오 API 는 목이다.
 * 웹훅 처리는 같은 스레드에서 바로 도는 executor 로 바꿔 끼운다.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class KakaoLinkServiceTest {

    private static final String APP_ID = "1234567";
    private static final String ADMIN_KEY = "admin-key-secret";
    private static final String TOKEN = "kakao-access-token";
    private static final long KAKAO_ID = 4000000001L;
    private static final String UID = String.valueOf(KAKAO_ID);
    private static final UUID ME = UUID.fromString("55555555-5555-5555-5555-555555555555");

    @Mock KakaoAuthService kakaoAuthService;
    @Mock KakaoClient kakaoClient;
    @Mock EmailSignupPolicy signupPolicy;
    @Mock UserRepository userRepository;
    @Mock UserSocialAccountRepository socialAccountRepository;
    @Mock WithdrawnEmailService withdrawnEmailService;
    @Mock UserWithdrawalService userWithdrawalService;

    KakaoLinkService service;

    @BeforeEach
    void setUp() {
        service = newService(new KakaoProperties(APP_ID, ADMIN_KEY, null, null), Runnable::run);
        given(kakaoAuthService.verify(TOKEN)).willReturn(new KakaoClient.KakaoUser(KAKAO_ID, null, false, false));
    }

    // ── 연동 ───────────────────────────────────────────

    @Test
    void 이메일_회원은_카카오를_연결할_수_있고_이메일은_그대로다() {
        User me = user("me@example.com", "hash");
        given(userRepository.findById(ME)).willReturn(Optional.of(me));

        service.link(ME, TOKEN);

        ArgumentCaptor<UserSocialAccount> saved = ArgumentCaptor.forClass(UserSocialAccount.class);
        verify(socialAccountRepository).save(saved.capture());
        assertThat(saved.getValue().getProviderUserId()).isEqualTo(UID);
        assertThat(saved.getValue().getUser()).isSameAs(me);
        assertThat(me.getEmail()).isEqualTo("me@example.com");
    }

    @Test
    void 시행일_전에는_연동도_막는다() {
        willThrow(new EmailSignupPolicy.KakaoNotOpenException("x")).given(signupPolicy).requireKakaoOpen();

        assertThatThrownBy(() -> service.link(ME, TOKEN))
                .isInstanceOf(EmailSignupPolicy.KakaoNotOpenException.class);
        verifyNoInteractions(kakaoAuthService, socialAccountRepository);
    }

    @Test
    void 카카오_전용_회원은_연동할_수_없다() {
        given(userRepository.findById(ME)).willReturn(Optional.of(user(null, null)));

        assertThatThrownBy(() -> service.link(ME, TOKEN))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage(KakaoLinkService.KAKAO_MEMBER_CANNOT_LINK);
    }

    @Test
    void 이미_연결돼_있으면_카카오를_부르지도_않고_409() {
        given(userRepository.findById(ME)).willReturn(Optional.of(user("me@example.com", "hash")));
        given(socialAccountRepository.existsByUser_UserIdAndProvider(ME, SocialProvider.KAKAO)).willReturn(true);

        assertThatThrownBy(() -> service.link(ME, TOKEN))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage(KakaoLinkService.ALREADY_LINKED);
        verifyNoInteractions(kakaoAuthService);
    }

    @Test
    void 다른_회원에_연결된_카카오_계정이면_409() {
        given(userRepository.findById(ME)).willReturn(Optional.of(user("me@example.com", "hash")));
        given(socialAccountRepository.existsByProviderAndProviderUserId(SocialProvider.KAKAO, UID)).willReturn(true);

        assertThatThrownBy(() -> service.link(ME, TOKEN))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage(KakaoLinkService.LINKED_TO_OTHER);
        verify(socialAccountRepository, never()).save(any());
    }

    @Test
    void 동시에_눌러_unique_에_걸려도_409() {
        given(userRepository.findById(ME)).willReturn(Optional.of(user("me@example.com", "hash")));
        given(socialAccountRepository.save(any())).willThrow(new DataIntegrityViolationException("dup"));

        assertThatThrownBy(() -> service.link(ME, TOKEN))
                .isInstanceOf(IllegalStateException.class);
    }

    // ── 해제 ───────────────────────────────────────────

    @Test
    void 해제는_카카오에_먼저_끊고_나서_우리_쪽_행을_지운다() {
        UserSocialAccount linked = account(user("me@example.com", "hash"));
        given(userRepository.findById(ME)).willReturn(Optional.of(linked.getUser()));
        given(socialAccountRepository.findByUser_UserIdAndProvider(ME, SocialProvider.KAKAO))
                .willReturn(Optional.of(linked));

        service.unlink(ME);

        InOrder order = inOrder(kakaoClient, socialAccountRepository);
        order.verify(kakaoClient).unlink(KAKAO_ID);
        order.verify(socialAccountRepository).delete(linked);
    }

    @Test
    void 카카오_장애면_우리_쪽_연결도_남긴다() {
        UserSocialAccount linked = account(user("me@example.com", "hash"));
        given(userRepository.findById(ME)).willReturn(Optional.of(linked.getUser()));
        given(socialAccountRepository.findByUser_UserIdAndProvider(ME, SocialProvider.KAKAO))
                .willReturn(Optional.of(linked));
        willThrow(new KakaoClient.UnavailableException("x")).given(kakaoClient).unlink(anyLong());

        assertThatThrownBy(() -> service.unlink(ME)).isInstanceOf(KakaoClient.UnavailableException.class);
        verify(socialAccountRepository, never()).delete(any());
    }

    @Test
    void 카카오_쪽에서_이미_끊겼으면_우리_쪽만_정리한다() {
        UserSocialAccount linked = account(user("me@example.com", "hash"));
        given(userRepository.findById(ME)).willReturn(Optional.of(linked.getUser()));
        given(socialAccountRepository.findByUser_UserIdAndProvider(ME, SocialProvider.KAKAO))
                .willReturn(Optional.of(linked));
        willThrow(new KakaoClient.AlreadyUnlinkedException("x")).given(kakaoClient).unlink(anyLong());

        service.unlink(ME);

        verify(socialAccountRepository).delete(linked);
    }

    @Test
    void 카카오_전용_회원은_해제할_수_없다() {
        given(userRepository.findById(ME)).willReturn(Optional.of(user(null, null)));

        assertThatThrownBy(() -> service.unlink(ME))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage(KakaoLinkService.KAKAO_MEMBER_CANNOT_UNLINK);
        verifyNoInteractions(kakaoClient);
    }

    @Test
    void 연동이_없으면_아무것도_하지_않는다() {
        given(userRepository.findById(ME)).willReturn(Optional.of(user("me@example.com", "hash")));
        given(socialAccountRepository.findByUser_UserIdAndProvider(ME, SocialProvider.KAKAO))
                .willReturn(Optional.empty());

        service.unlink(ME);

        verifyNoInteractions(kakaoClient);
    }

    // ── 웹훅 ───────────────────────────────────────────

    @Test
    void 어드민_키가_틀리면_받지_않는다() {
        assertThat(service.acceptUnlinkCallback("KakaoAK wrong", APP_ID, UID, "UNLINK_FROM_APPS")).isFalse();
        verifyNoInteractions(socialAccountRepository, userWithdrawalService);
    }

    @Test
    void 다른_앱_ID_면_받지_않는다() {
        assertThat(service.acceptUnlinkCallback("KakaoAK " + ADMIN_KEY, "999", UID, "UNLINK_FROM_APPS")).isFalse();
    }

    @Test
    void 어드민_키가_설정되지_않았으면_받지_않는다() {
        service = newService(new KakaoProperties(APP_ID, null, null, null), Runnable::run);

        assertThat(service.acceptUnlinkCallback("KakaoAK ", APP_ID, UID, "UNLINK_FROM_APPS")).isFalse();
    }

    @Test
    void 카카오_전용_회원은_탈퇴와_같이_처리한다_재가입_차단은_남기지_않는다() {
        User kakaoOnly = user(null, null);
        given(socialAccountRepository.findByProviderAndProviderUserId(SocialProvider.KAKAO, UID))
                .willReturn(Optional.of(account(kakaoOnly)));

        assertThat(service.acceptUnlinkCallback("KakaoAK " + ADMIN_KEY, APP_ID, UID, "ACCOUNT_DELETE")).isTrue();

        verify(userWithdrawalService).withdraw(ME, null, WithdrawalReason.SELF);
        verify(socialAccountRepository, never()).delete(any());
        // 카카오는 이미 끊었다. 우리가 다시 끊지 않는다.
        verifyNoInteractions(kakaoClient);
    }

    @Test
    void 연동한_이메일_회원은_연동만_지운다() {
        UserSocialAccount linked = account(user("me@example.com", "hash"));
        given(socialAccountRepository.findByProviderAndProviderUserId(SocialProvider.KAKAO, UID))
                .willReturn(Optional.of(linked));

        assertThat(service.acceptUnlinkCallback("KakaoAK " + ADMIN_KEY, APP_ID, UID, "UNLINK_FROM_APPS")).isTrue();

        verify(socialAccountRepository).delete(linked);
        verifyNoInteractions(userWithdrawalService);
    }

    @Test
    void 회원이_없거나_처리_중_오류가_나도_200() {
        given(socialAccountRepository.findByProviderAndProviderUserId(SocialProvider.KAKAO, UID))
                .willThrow(new RuntimeException("db down"));

        assertThat(service.acceptUnlinkCallback("KakaoAK " + ADMIN_KEY, APP_ID, UID, "UNLINK_FROM_APPS")).isTrue();
    }

    @Test
    void 대기열이_가득_차도_카카오에는_200() {
        service = newService(new KakaoProperties(APP_ID, ADMIN_KEY, null, null),
                task -> { throw new RejectedExecutionException("full"); });

        assertThat(service.acceptUnlinkCallback("KakaoAK " + ADMIN_KEY, APP_ID, UID, "UNLINK_FROM_APPS")).isTrue();
        verifyNoInteractions(userWithdrawalService);
    }

    private KakaoLinkService newService(KakaoProperties properties, java.util.concurrent.Executor executor) {
        return new KakaoLinkService(kakaoAuthService, kakaoClient, properties, signupPolicy, userRepository,
                socialAccountRepository, withdrawnEmailService, userWithdrawalService, executor);
    }

    private static User user(String email, String passwordHash) {
        User user = User.builder().email(email).password(passwordHash).nickname("멍멍").build();
        ReflectionTestUtils.setField(user, "userId", ME);
        return user;
    }

    private static UserSocialAccount account(User user) {
        return UserSocialAccount.builder().user(user).provider(SocialProvider.KAKAO).providerUserId(UID).build();
    }
}
