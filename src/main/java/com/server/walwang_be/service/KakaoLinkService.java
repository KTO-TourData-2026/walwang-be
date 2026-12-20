package com.server.walwang_be.service;

import com.server.walwang_be.client.KakaoClient;
import com.server.walwang_be.config.KakaoProperties;
import com.server.walwang_be.entity.LoginType;
import com.server.walwang_be.entity.SocialProvider;
import com.server.walwang_be.entity.User;
import com.server.walwang_be.entity.UserSocialAccount;
import com.server.walwang_be.entity.WithdrawalReason;
import com.server.walwang_be.repo.UserRepository;
import com.server.walwang_be.repo.UserSocialAccountRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

/**
 * 카카오 연동·해제(KAN-34)와 카카오 쪽 연결 끊기 웹훅(KAN-35).
 *
 * 연동: 이메일 회원(2026-12-21까지 가입)이 설정에서 카카오를 연결한다. 그 뒤로는 카카오로도 로그인할 수 있어
 *       비밀번호를 잊었을 때 대체 수단이 된다. 이메일 로그인은 그대로다. 회원의 이메일은 건드리지 않는다.
 * 해제: 이메일 회원만. 카카오 전용 회원은 해제하면 로그인할 길이 없어져 탈퇴로 안내한다.
 * 웹훅: 이용자가 카카오 쪽(카카오계정 관리, 계정 탈퇴, 고객센터)에서 연결을 끊으면 카카오가 알려준다.
 *       카카오 전용 회원은 탈퇴, 연동한 이메일 회원은 연동만 지운다(약관 14조 3항, 처리방침 5조 ④).
 *       우리 서버가 직접 끊은 경우(해제·탈퇴)에는 오지 않는다.
 */
@Slf4j
@Service
public class KakaoLinkService {

    static final String KAKAO_MEMBER_CANNOT_LINK = "카카오로 가입한 계정입니다.";
    static final String ALREADY_LINKED = "이미 카카오 계정이 연결돼 있습니다.";
    static final String LINKED_TO_OTHER = "다른 계정에 연결된 카카오 계정입니다.";
    static final String KAKAO_MEMBER_CANNOT_UNLINK =
            "카카오로 가입한 계정은 연결을 해제할 수 없습니다. 탈퇴를 이용해 주세요.";

    private static final String KAKAO_AK_PREFIX = "KakaoAK ";

    private final KakaoAuthService kakaoAuthService;
    private final KakaoClient kakaoClient;
    private final KakaoProperties kakaoProperties;
    private final EmailSignupPolicy signupPolicy;
    private final UserRepository userRepository;
    private final UserSocialAccountRepository socialAccountRepository;
    private final WithdrawnEmailService withdrawnEmailService;
    private final UserWithdrawalService userWithdrawalService;
    private final Executor kakaoExecutor;

    public KakaoLinkService(KakaoAuthService kakaoAuthService,
                            KakaoClient kakaoClient,
                            KakaoProperties kakaoProperties,
                            EmailSignupPolicy signupPolicy,
                            UserRepository userRepository,
                            UserSocialAccountRepository socialAccountRepository,
                            WithdrawnEmailService withdrawnEmailService,
                            UserWithdrawalService userWithdrawalService,
                            @Qualifier("kakaoExecutor") Executor kakaoExecutor) {
        this.kakaoAuthService = kakaoAuthService;
        this.kakaoClient = kakaoClient;
        this.kakaoProperties = kakaoProperties;
        this.signupPolicy = signupPolicy;
        this.userRepository = userRepository;
        this.socialAccountRepository = socialAccountRepository;
        this.withdrawnEmailService = withdrawnEmailService;
        this.userWithdrawalService = userWithdrawalService;
        this.kakaoExecutor = kakaoExecutor;
    }

    // ── 연동 (KAN-34) ─────────────────────────────────

    /**
     * POST /user/me/social/kakao. 카카오 회원번호를 처음 받는 일이라 12/24 전에는 404.
     * 토큰 확인은 카카오 로그인과 같다(우리 앱 토큰인지 → 회원번호).
     */
    public void link(UUID userId, String kakaoAccessToken) {
        signupPolicy.requireKakaoOpen();
        User user = loadUser(userId);
        if (!user.hasPassword()) {
            throw new IllegalArgumentException(KAKAO_MEMBER_CANNOT_LINK);
        }
        if (socialAccountRepository.existsByUser_UserIdAndProvider(userId, SocialProvider.KAKAO)) {
            throw new IllegalStateException(ALREADY_LINKED);
        }

        String providerUserId = String.valueOf(kakaoAuthService.verify(kakaoAccessToken).id());
        if (socialAccountRepository.existsByProviderAndProviderUserId(SocialProvider.KAKAO, providerUserId)) {
            throw new IllegalStateException(LINKED_TO_OTHER);
        }
        // 해지 이력이 있는 카카오 계정은 연동으로도 다시 들어오지 못한다(약관 14조 6항).
        if (withdrawnEmailService.blocked(KakaoAuthService.withdrawnKey(providerUserId))) {
            throw new IllegalStateException(KakaoAuthService.UNAVAILABLE_ACCOUNT);
        }

        try {
            socialAccountRepository.save(UserSocialAccount.builder()
                    .user(user)
                    .provider(SocialProvider.KAKAO)
                    .providerUserId(providerUserId)
                    .build());
        } catch (DataIntegrityViolationException e) {
            // 연동 버튼을 두 번 눌렀거나, 같은 순간 다른 회원이 같은 카카오 계정을 연결했다.
            throw new IllegalStateException(LINKED_TO_OTHER);
        }
    }

    // ── 해제 (KAN-34) ─────────────────────────────────

    /**
     * DELETE /user/me/social/kakao. 카카오에 먼저 끊기를 요청하고, 성공하면 우리 쪽 행을 지운다.
     * 순서를 거꾸로 하면 카카오 호출이 실패했을 때 우리 쪽만 끊겨, 카카오에는 연결이 남는다.
     * 카카오가 "이미 끊김"이라 하면 그대로 지운다. 연동이 없으면 할 일이 없어 그냥 끝낸다(멱등).
     */
    public void unlink(UUID userId) {
        User user = loadUser(userId);
        if (user.loginType() == LoginType.KAKAO) {
            throw new IllegalArgumentException(KAKAO_MEMBER_CANNOT_UNLINK);
        }
        Optional<UserSocialAccount> account =
                socialAccountRepository.findByUser_UserIdAndProvider(userId, SocialProvider.KAKAO);
        if (account.isEmpty()) {
            return;
        }

        try {
            kakaoClient.unlink(Long.parseLong(account.get().getProviderUserId()));
        } catch (KakaoClient.AlreadyUnlinkedException e) {
            // 카카오 쪽은 이미 끊겼다. 우리 쪽만 정리하면 된다.
        }
        socialAccountRepository.delete(account.get());
    }

    // ── 연결 끊기 웹훅 (KAN-35) ──────────────────────

    /**
     * 카카오가 보낸 요청인지 확인하고, 맞으면 처리를 뒤로 넘긴다. 컨트롤러는 true 면 200, false 면 401.
     *
     * 확인: Authorization 이 "KakaoAK {우리 어드민 키}"인지, app_id 가 우리 앱인지.
     * 회원이 없거나 처리 중 오류가 나도 카카오에는 200 이다 — 실패가 쌓이면 카카오가 웹훅을 끈다.
     * 어드민 키가 설정되지 않았으면 확인할 수 없으니 받지 않는다(진짜 카카오 요청도 401이 된다 — 오류 로그로 알린다).
     */
    public boolean acceptUnlinkCallback(String authorization, String appId, String kakaoUserId, String referrerType) {
        if (!kakaoProperties.adminConfigured()) {
            log.error("kakao.admin-key 가 설정되지 않아 카카오 연결 끊기 웹훅을 확인할 수 없습니다.");
            return false;
        }
        if (!constantTimeEquals(authorization, KAKAO_AK_PREFIX + kakaoProperties.adminKey())
                || !kakaoProperties.appId().trim().equals(appId)) {
            log.warn("카카오 연결 끊기 웹훅 확인 실패 appId={}", appId);
            return false;
        }
        if (kakaoUserId == null || kakaoUserId.isBlank()) {
            return true;
        }

        try {
            kakaoExecutor.execute(() -> processUnlinkCallback(kakaoUserId.trim(), referrerType));
        } catch (RejectedExecutionException e) {
            // 대기열이 찼다. 카카오는 실패한 웹훅을 다시 보내지 않으므로 이 건은 놓친다 — 로그로 남겨 사람이 처리한다.
            // 카카오 회원번호는 개인정보라 남기지 않는다. referrer 와 시각으로 카카오 쪽 기록과 맞춰 본다.
            log.error("카카오 연결 끊기 웹훅 대기열이 가득 차 처리하지 못했습니다 referrer={}", referrerType);
        }
        return true;
    }

    /**
     * 웹훅 처리 본체. 카카오 전용 회원은 탈퇴와 같이, 연동한 이메일 회원은 연동만 지운다.
     * 어떤 오류도 밖으로 내지 않는다(이미 200을 돌려줬다).
     *
     * 탈퇴 사유는 SELF 다 — 이용자가 스스로 카카오에서 연결을 끊은 것이라 재가입 차단 해시를 남기지 않는다.
     * 우리 쪽에서 카카오 연결 끊기를 다시 부르지 않는다(이미 끊겼다). KAN-40에서 탈퇴에 끊기 호출을 넣을 때
     * 이 경로는 제외해야 한다.
     */
    void processUnlinkCallback(String kakaoUserId, String referrerType) {
        try {
            Optional<UserSocialAccount> account =
                    socialAccountRepository.findByProviderAndProviderUserId(SocialProvider.KAKAO, kakaoUserId);
            if (account.isEmpty()) {
                log.info("카카오 연결 끊기 웹훅: 연결된 회원 없음 referrer={}", referrerType);
                return;
            }
            UserSocialAccount linked = account.get();
            User user = linked.getUser();
            if (user.loginType() == LoginType.KAKAO) {
                userWithdrawalService.withdraw(user.getUserId(), null, WithdrawalReason.SELF);
                log.info("카카오 연결 끊기 웹훅: 카카오 전용 회원 탈퇴 처리 referrer={}", referrerType);
            } else {
                socialAccountRepository.delete(linked);
                log.info("카카오 연결 끊기 웹훅: 이메일 회원 연동 해제 referrer={}", referrerType);
            }
        } catch (RuntimeException e) {
            log.error("카카오 연결 끊기 웹훅 처리 실패 cause={}", e.getClass().getSimpleName(), e);
        }
    }

    private User loadUser(UUID userId) {
        return userRepository.findById(userId)
                .orElseThrow(() -> new BadCredentialsException("존재하지 않는 사용자입니다."));
    }

    private static boolean constantTimeEquals(String actual, String expected) {
        if (actual == null) {
            return false;
        }
        return MessageDigest.isEqual(
                actual.getBytes(StandardCharsets.UTF_8), expected.getBytes(StandardCharsets.UTF_8));
    }
}
