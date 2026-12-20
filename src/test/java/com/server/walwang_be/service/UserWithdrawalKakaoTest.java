package com.server.walwang_be.service;

import com.server.walwang_be.client.KakaoClient;
import com.server.walwang_be.client.SupabaseStorageClient;
import com.server.walwang_be.config.KakaoProperties;
import com.server.walwang_be.entity.SocialProvider;
import com.server.walwang_be.entity.User;
import com.server.walwang_be.entity.UserSocialAccount;
import com.server.walwang_be.entity.WithdrawalReason;
import com.server.walwang_be.repo.PassportRepository;
import com.server.walwang_be.repo.RefreshTokenRepository;
import com.server.walwang_be.repo.ReviewReportRepository;
import com.server.walwang_be.repo.ReviewRepository;
import com.server.walwang_be.repo.SavedCourseRepository;
import com.server.walwang_be.repo.SavedStoreRepository;
import com.server.walwang_be.repo.TokenBlacklistRepository;
import com.server.walwang_be.repo.UserAgreementRepository;
import com.server.walwang_be.repo.UserRepository;
import com.server.walwang_be.repo.UserSocialAccountRepository;
import com.server.walwang_be.security.JwtProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/** KAN-40 탈퇴: 카카오 연결 끊기, 해지 시 카카오 회원번호 해시, 프로필 사진 파일. */
class UserWithdrawalKakaoTest {

    private final UserRepository userRepository = mock(UserRepository.class);
    private final WithdrawnEmailService withdrawnEmailService = mock(WithdrawnEmailService.class);
    private final SupabaseStorageClient storageClient = mock(SupabaseStorageClient.class);
    private final UserSocialAccountRepository socialAccountRepository = mock(UserSocialAccountRepository.class);
    private final KakaoUnlinkRetrier retrier = mock(KakaoUnlinkRetrier.class);
    private final UserWithdrawalService service = new UserWithdrawalService(
            userRepository, withdrawnEmailService, mock(UserAgreementRepository.class),
            mock(ReviewRepository.class), mock(ReviewReportRepository.class), mock(PassportRepository.class),
            mock(SavedStoreRepository.class), mock(SavedCourseRepository.class),
            mock(RefreshTokenRepository.class), mock(TokenBlacklistRepository.class),
            mock(ReviewService.class), mock(EmbeddingService.class), storageClient, mock(JwtProvider.class),
            socialAccountRepository, retrier);

    private final UUID userId = UUID.randomUUID();
    private User user;

    @BeforeEach
    void setUp() {
        user = mock(User.class);
        given(user.getProfileImageUrl()).willReturn("https://x/profiles/me.jpg");
        given(userRepository.findById(userId)).willReturn(Optional.of(user));
        UserSocialAccount account = mock(UserSocialAccount.class);
        given(account.getProviderUserId()).willReturn("12345");
        given(socialAccountRepository.findByUser_UserIdAndProvider(userId, SocialProvider.KAKAO))
                .willReturn(Optional.of(account));
    }

    @Test
    void 자진_탈퇴는_카카오를_끊고_해시를_남기지_않는다() {
        service.withdraw(userId, null, WithdrawalReason.SELF);

        verify(retrier).unlinkLater(12345L);
        verify(withdrawnEmailService, never()).record(any(), any());
        verify(storageClient).deleteByPublicUrlQuietly("https://x/profiles/me.jpg");
    }

    @Test
    void 해지는_카카오_회원번호_해시를_남긴다_이메일이_없어도() {
        service.withdraw(userId, null, WithdrawalReason.TERMINATED);

        verify(withdrawnEmailService).record("kakao:12345", WithdrawalReason.TERMINATED);
        verify(withdrawnEmailService, times(1)).record(any(), any());
        verify(retrier).unlinkLater(12345L);
    }

    @Test
    void 해지는_이메일과_카카오_둘_다_남긴다() {
        given(user.getEmail()).willReturn("a@b.com");

        service.withdraw(userId, null, WithdrawalReason.TERMINATED);

        verify(withdrawnEmailService).record("a@b.com", WithdrawalReason.TERMINATED);
        verify(withdrawnEmailService).record("kakao:12345", WithdrawalReason.TERMINATED);
    }

    @Test
    void 카카오_웹훅으로_온_탈퇴는_다시_끊지_않는다() {
        service.withdrawUnlinkedByKakao(userId);

        verify(retrier, never()).unlinkLater(anyLong());
        verify(withdrawnEmailService, never()).record(any(), any());
    }

    @Test
    void 카카오_장애면_세_번까지_시도하고_이미_끊김은_성공으로_본다() {
        KakaoClient client = mock(KakaoClient.class);
        KakaoProperties properties = mock(KakaoProperties.class);
        given(properties.adminConfigured()).willReturn(true);
        KakaoUnlinkRetrier real = spy(new KakaoUnlinkRetrier(client, properties, Runnable::run));
        org.mockito.Mockito.doReturn(true).when(real).sleep(any(Duration.class));

        willThrow(new KakaoClient.UnavailableException("down")).given(client).unlink(1L);
        real.unlinkLater(1L);
        verify(client, times(3)).unlink(1L);

        willThrow(new KakaoClient.AlreadyUnlinkedException("gone")).given(client).unlink(2L);
        real.unlinkLater(2L);
        verify(client, times(1)).unlink(eq(2L));
    }
}
