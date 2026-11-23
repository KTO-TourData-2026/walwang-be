package com.server.walwang_be.service;

import com.server.walwang_be.client.KakaoClient;
import com.server.walwang_be.config.KakaoProperties;
import com.server.walwang_be.dto.KakaoSignUpRequest;
import com.server.walwang_be.dto.TokenResponse;
import com.server.walwang_be.entity.LoginType;
import com.server.walwang_be.entity.SocialProvider;
import com.server.walwang_be.entity.User;
import com.server.walwang_be.entity.UserSocialAccount;
import com.server.walwang_be.repo.KakaoSignupTokenRepository;
import com.server.walwang_be.repo.UserAgreementRepository;
import com.server.walwang_be.repo.UserRepository;
import com.server.walwang_be.repo.UserSocialAccountRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * 카카오 로그인·가입 (KAN-33).
 *
 * 흐름
 *   1. 앱이 카카오 SDK 로 로그인 → 카카오 Access Token 을 POST /user/oauth/kakao 로 보낸다
 *   2. 서버가 토큰을 확인한다 — access_token_info 의 app_id 가 우리 앱인지(다른 앱 토큰 거부),
 *      그다음 /v2/user/me 로 회원번호·이메일
 *   3. 연결된 회원(카카오 전용 회원, 카카오를 연동한 이메일 회원)이 있으면 LOGIN
 *   4. 없으면 회원번호를 서버에 10분 맡기고 signupToken 을 준다 → SIGNUP_REQUIRED
 *   5. 앱이 닉네임·약관 동의를 받아 POST /user/oauth/kakao/signUp
 *
 * 카카오 호출은 트랜잭션 밖에서 한다. 카카오가 느리면 그동안 DB 커넥션을 붙잡게 된다(KAN-75).
 * 토큰 발급(Redis)도 커밋이 끝난 뒤에 한다 — 커밋이 실패했는데 토큰만 나가면 없는 회원의 토큰이 된다.
 *
 * 저장하지 않는 것: 카카오 Access Token, 프로필 사진, 연령대(처리방침 12-22판).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KakaoAuthService {

    static final String EMAIL_ACCOUNT_EXISTS =
            "이 이메일로 가입된 계정이 있습니다. 이메일로 로그인한 뒤 설정에서 카카오를 연결해 주세요.";
    static final String SIGNUP_EXPIRED = "가입 시간이 지났습니다. 카카오 로그인을 다시 해 주세요.";
    static final String UNAVAILABLE_ACCOUNT = "현재 가입할 수 없는 계정입니다.";
    static final String ALREADY_SIGNED_UP = "이미 가입된 카카오 계정입니다. 카카오 로그인을 다시 해 주세요.";

    private final KakaoClient kakaoClient;
    private final KakaoProperties kakaoProperties;
    private final EmailSignupPolicy signupPolicy;
    private final UserRepository userRepository;
    private final UserSocialAccountRepository socialAccountRepository;
    private final UserAgreementRepository userAgreementRepository;
    private final WithdrawnEmailService withdrawnEmailService;
    private final KakaoSignupTokenRepository signupTokenRepository;
    private final UserService userService;
    private final TransactionTemplate transactionTemplate;

    /**
     * 해지 이력 확인에 쓰는 키. withdrawn_email 은 이메일 해시 테이블이지만 카카오 회원번호 해시도
     * 같은 방식으로 30일 보관한다(API 명세서 v2). 이메일과 겹치지 않게 접두어를 붙인다.
     * 해지 시 이 키로 기록하는 일은 회원 탈퇴 처리 수정(KAN-40)에서 한다.
     */
    static String withdrawnKey(String providerUserId) {
        return "kakao:" + providerUserId;
    }

    /** POST /user/oauth/kakao */
    public LoginOutcome login(String kakaoAccessToken) {
        signupPolicy.requireKakaoOpen();
        KakaoClient.KakaoUser kakao = verify(kakaoAccessToken);
        String providerUserId = String.valueOf(kakao.id());

        LoginOutcome outcome = transactionTemplate.execute(status -> {
            Optional<UserSocialAccount> account =
                    socialAccountRepository.findByProviderAndProviderUserId(SocialProvider.KAKAO, providerUserId);
            if (account.isPresent()) {
                User user = account.get().getUser();
                if (user.loginType() == LoginType.KAKAO) {
                    syncEmail(user, kakao.usableEmail().orElse(null));
                }
                return LoginOutcome.loggedIn(user.getUserId());
            }
            return LoginOutcome.signupRequired(prepareSignup(providerUserId, kakao.usableEmail().orElse(null)));
        });

        if (outcome.userId() != null) {
            return outcome.withTokens(userService.issueTokens(outcome.userId()));
        }
        return outcome;
    }

    /** POST /user/oauth/kakao/signUp */
    public TokenResponse signUp(KakaoSignUpRequest request) {
        signupPolicy.requireKakaoOpen();
        KakaoSignupTokenRepository.Ticket ticket = signupTokenRepository.find(request.signupToken())
                .orElseThrow(() -> new AccessDeniedException(SIGNUP_EXPIRED));
        UserService.validateRequiredAgreements(request.agreements());

        UUID userId;
        try {
            userId = transactionTemplate.execute(status -> createUser(ticket, request));
        } catch (DataIntegrityViolationException e) {
            // 가입 버튼을 두 번 눌러 같은 회원번호·닉네임으로 동시에 들어온 경우. unique 제약이 막았다.
            throw new IllegalStateException(ALREADY_SIGNED_UP);
        }

        signupTokenRepository.delete(request.signupToken());
        return userService.issueTokens(userId);
    }

    /**
     * 카카오 토큰 확인. 우리 앱에서 발급된 토큰인지 먼저 본다 — 다른 앱이 받은 토큰으로 /v2/user/me 를
     * 부르면 그 앱 기준 회원번호가 나와, 엉뚱한 사람으로 로그인될 수 있다.
     */
    private KakaoClient.KakaoUser verify(String kakaoAccessToken) {
        if (!kakaoProperties.configured()) {
            log.error("kakao.app-id 가 설정되지 않아 카카오 로그인을 막았습니다.");
            throw new KakaoClient.UnavailableException("카카오 로그인을 사용할 수 없습니다. 잠시 후 다시 시도해 주세요.");
        }
        KakaoClient.TokenInfo info = kakaoClient.tokenInfo(kakaoAccessToken);
        if (!kakaoProperties.appId().trim().equals(String.valueOf(info.appId()))) {
            log.warn("다른 앱에서 발급된 카카오 토큰을 거절했습니다 appId={}", info.appId());
            throw new KakaoClient.InvalidTokenException("카카오 로그인 정보가 올바르지 않습니다. 다시 로그인해 주세요.");
        }
        KakaoClient.KakaoUser user = kakaoClient.me(kakaoAccessToken);
        if (user.id() != info.userId()) {
            // 두 호출 사이에 토큰이 바뀔 수는 없다. 그래도 어긋나면 어느 쪽도 믿지 않는다.
            throw new KakaoClient.InvalidTokenException("카카오 로그인 정보가 올바르지 않습니다. 다시 로그인해 주세요.");
        }
        return user;
    }

    /**
     * 처음 보는 카카오 계정. 가입해도 되는지 보고 signupToken 을 만든다.
     *
     * 같은 이메일의 "이메일 회원"이 있으면 자동으로 이어 붙이지 않고 409 — 카카오 이메일이 우리 회원의 것인지
     * 우리는 확인한 적이 없다. 이메일로 로그인한 뒤 설정에서 연결하게 한다(KAN-34).
     * 같은 이메일을 다른 카카오 전용 회원이 갖고 있으면(카카오에서 이메일을 옮긴 경우) 막지 않고 이메일 없이 가입시킨다.
     */
    private String prepareSignup(String providerUserId, String email) {
        if (withdrawnEmailService.blocked(withdrawnKey(providerUserId))) {
            throw new IllegalStateException(UNAVAILABLE_ACCOUNT);
        }
        String usable = null;
        if (email != null) {
            List<User> owners = userRepository.findAllByEmailIgnoreCase(email.trim());
            if (owners.stream().anyMatch(User::hasPassword)) {
                throw new IllegalStateException(EMAIL_ACCOUNT_EXISTS);
            }
            usable = owners.isEmpty() ? UserService.normalizeEmail(email) : null;
        }
        return signupTokenRepository.issue(providerUserId, usable);
    }

    private UUID createUser(KakaoSignupTokenRepository.Ticket ticket, KakaoSignUpRequest request) {
        if (socialAccountRepository.existsByProviderAndProviderUserId(SocialProvider.KAKAO, ticket.providerUserId())) {
            throw new IllegalStateException(ALREADY_SIGNED_UP);
        }
        if (withdrawnEmailService.blocked(withdrawnKey(ticket.providerUserId()))) {
            throw new IllegalStateException(UNAVAILABLE_ACCOUNT);
        }
        if (userRepository.existsByNickname(request.nickname())) {
            throw new IllegalStateException("이미 사용 중인 닉네임입니다.");
        }
        // signupToken 을 받은 뒤 10분 사이에 누가 그 이메일을 가져갔으면 이메일 없이 가입시킨다.
        String email = ticket.email();
        if (email != null && userRepository.existsByEmailIgnoreCase(email)) {
            email = null;
        }

        User user = userRepository.save(User.builder()
                .email(email)
                .nickname(request.nickname())
                .build());
        socialAccountRepository.save(UserSocialAccount.builder()
                .user(user)
                .provider(SocialProvider.KAKAO)
                .providerUserId(ticket.providerUserId())
                .build());
        userAgreementRepository.saveAll(UserService.toAgreements(user, request.agreements()));
        return user.getUserId();
    }

    /**
     * 카카오 전용 회원의 이메일을 로그인할 때마다 최신으로 맞춘다. 카카오에서 이메일을 바꾸면
     * 우리 쪽은 옛 주소로 남아 고지 메일이 엉뚱한 곳으로 가기 때문이다.
     * 카카오가 더는 주지 않으면(동의 철회, 유효하지 않음) 지운다 — 처리방침 4조 "동의 철회 시까지".
     * 바꾸려는 주소를 다른 회원이 쓰고 있으면 저장할 수 없어 지운다.
     */
    private void syncEmail(User user, String kakaoEmail) {
        String next = kakaoEmail == null ? null : UserService.normalizeEmail(kakaoEmail);
        if (Objects.equals(next, user.getEmail())) {
            return;
        }
        if (next != null && userRepository.existsByEmailIgnoreCase(next)) {
            next = null;
        }
        user.syncKakaoEmail(next);
    }

    /**
     * login 결과. userId 는 트랜잭션 안에서 정한 값, tokens 는 커밋 뒤에 발급한 값이다.
     * 컨트롤러는 tokens 가 있으면 LOGIN, signupToken 이 있으면 SIGNUP_REQUIRED 로 내보낸다.
     */
    public record LoginOutcome(UUID userId, TokenResponse tokens, String signupToken) {

        static LoginOutcome loggedIn(UUID userId) {
            return new LoginOutcome(userId, null, null);
        }

        static LoginOutcome signupRequired(String signupToken) {
            return new LoginOutcome(null, null, signupToken);
        }

        LoginOutcome withTokens(TokenResponse tokens) {
            return new LoginOutcome(userId, tokens, null);
        }
    }
}
