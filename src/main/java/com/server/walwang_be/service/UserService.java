package com.server.walwang_be.service;

import com.server.walwang_be.entity.BlindStatus;
import com.server.walwang_be.dto.AgreementRequest;
import com.server.walwang_be.dto.LoginRequest;
import com.server.walwang_be.dto.SignUpRequest;
import com.server.walwang_be.dto.TokenResponse;
import com.server.walwang_be.dto.MyReviewResponse;
import com.server.walwang_be.dto.UserPatchRequest;
import com.server.walwang_be.dto.UserProfileResponse;
import com.server.walwang_be.entity.FriendRequestStatus;
import com.server.walwang_be.entity.SocialProvider;
import com.server.walwang_be.entity.TermCode;
import com.server.walwang_be.entity.User;
import com.server.walwang_be.entity.UserAgreement;
import com.server.walwang_be.repo.FriendRequestRepository;
import com.server.walwang_be.repo.FriendshipRepository;
import com.server.walwang_be.repo.LoginAttemptRepository;
import com.server.walwang_be.repo.PassportRepository;
import com.server.walwang_be.repo.RefreshTokenRepository;
import com.server.walwang_be.repo.ReviewRepository;
import com.server.walwang_be.repo.SavedStoreRepository;
import com.server.walwang_be.repo.TokenBlacklistRepository;
import com.server.walwang_be.repo.UserAgreementRepository;
import com.server.walwang_be.repo.UserRepository;
import com.server.walwang_be.repo.UserSocialAccountRepository;
import com.server.walwang_be.security.JwtProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class UserService {

    /**
     * 내 화면에서 보이는 리뷰 상태. 보류(HELD, KAN-79)된 리뷰도 작성자 본인에게는 평소처럼 보인다 —
     * 보류됐다는 사실을 알리지 않는다. 남의 화면·집계에서만 빠진다.
     */
    private static final java.util.List<BlindStatus> OWN_VISIBLE = java.util.List.of(BlindStatus.NORMAL, BlindStatus.HELD);

    /** 이메일이 없는 경우와 비밀번호가 틀린 경우를 같은 문장으로 답한다 — 가입 여부를 알려주지 않는다. */
    static final String LOGIN_FAILED = "이메일 또는 비밀번호가 올바르지 않습니다.";
    static final String LOGIN_LOCKED = "로그인 시도가 너무 많습니다. 15분 뒤에 다시 시도해 주세요.";

    private final UserRepository userRepository;
    private final UserAgreementRepository userAgreementRepository;
    private final ReviewRepository reviewRepository;
    private final PassportRepository passportRepository;
    private final SavedStoreRepository savedStoreRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final TokenBlacklistRepository tokenBlacklistRepository;
    private final WithdrawnEmailService withdrawnEmailService;
    private final EmailVerificationService emailVerificationService;
    private final PasswordEncoder passwordEncoder;
    private final JwtProvider jwtProvider;
    private final EmailSignupPolicy emailSignupPolicy;
    private final EmailHasher emailHasher;
    private final LoginAttemptRepository loginAttemptRepository;
    private final FriendshipRepository friendshipRepository;
    private final FriendRequestRepository friendRequestRepository;
    private final UserSocialAccountRepository userSocialAccountRepository;

    /**
     * 마이 화면. 리뷰·도장·저장 개수는 목록 API가 페이징이라 여기서 따로 센다.
     *
     * 숫자는 저마다 대응하는 목록과 같은 기준으로 센다 — 어긋나면 "리뷰 5개"라고 적힌 화면에
     * 리뷰가 8개 나온다. 리뷰·도장은 목록이 축을 섞으므로 여기서도 섞어 세고,
     * 저장 장소는 목록이 축을 가르므로 demo가 정한 쪽만 센다.
     *
     * @param demo 저장 장소 수에만 걸린다
     */
    @Transactional(readOnly = true)
    public UserProfileResponse findMe(UUID userId, boolean demo) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new BadCredentialsException("존재하지 않는 사용자입니다."));

        return UserProfileResponse.of(user,
                reviewRepository.countByUser_UserIdAndBlindStatusIn(userId, OWN_VISIBLE),
                passportRepository.countByUser_UserId(userId),
                savedStoreRepository.countByUser_UserIdAndDemo(userId, demo),
                friendshipRepository.countByUser_UserId(userId),
                hasUnreadFriendRequest(user),
                userSocialAccountRepository.existsByUser_UserIdAndProvider(userId, SocialProvider.KAKAO));
    }

    /**
     * 받은 요청함을 마지막으로 본 뒤 들어온 대기 요청이 있는지 (KAN-165).
     * 한 번도 안 봤으면 대기 요청이 하나라도 있으면 true 다.
     */
    private boolean hasUnreadFriendRequest(User user) {
        Instant seenAt = user.getFriendRequestsSeenAt();
        return seenAt == null
                ? friendRequestRepository.existsByAddressee_UserIdAndStatus(user.getUserId(), FriendRequestStatus.PENDING)
                : friendRequestRepository.existsByAddressee_UserIdAndStatusAndCreatedAtAfter(
                        user.getUserId(), FriendRequestStatus.PENDING, seenAt);
    }

    /**
     * 내가 쓴 리뷰 목록. 최신순.
     * 인증을 거치지 않은 리뷰도 내 것이면 그대로 나온다 — 남에게만 안 보일 뿐이다.
     * 시연 리뷰도 함께 나온다(ReviewRepository).
     *
     * @param demo 가게 이름에만 쓴다 — 시연 모드면 가명으로 나간다. 목록을 거르지는 않는다.
     */
    @Transactional(readOnly = true)
    public List<MyReviewResponse> findMyReviews(UUID userId, int page, int size, boolean demo) {
        return reviewRepository
                .findByUser_UserIdAndBlindStatusInOrderByCreatedAtDesc(
                        userId, OWN_VISIBLE, PageRequest.of(page, size))
                .map(review -> MyReviewResponse.from(review, demo))
                .getContent();
    }

    /**
     * 가입. 이메일 인증 토큰을 맨 먼저 본다 — 인증하지 않은 주소로는 가입 여부·차단 여부를
     * 되묻는 것조차 할 수 없게 하려는 것이다. 토큰은 커밋이 확정된 뒤에 소비한다.
     * 중간에 실패하면 다시 인증하지 않고 바로 재시도할 수 있다.
     *
     * 2026-12-24부터는 그보다도 먼저 410으로 막는다(EmailSignupPolicy, KAN-36).
     * 주소는 소문자로 맞춰 저장한다 — 대소문자만 다른 주소로 두 번 가입하지 못하게(KAN-38).
     */
    @Transactional
    public void signUp(SignUpRequest request) {
        emailSignupPolicy.requireOpen();

        Instant verifiedAt = emailVerificationService.requireVerified(
                request.verificationToken(), request.email());

        if (userRepository.existsByEmailIgnoreCase(request.email().trim())) {
            throw new IllegalStateException("이미 가입된 이메일입니다.");
        }
        // 해지 이력이 있는 주소(약관 4조 4항). 탈퇴 사실이 드러나지 않게 사유는 말하지 않는다.
        if (withdrawnEmailService.blocked(request.email())) {
            throw new IllegalStateException("현재 가입할 수 없는 이메일입니다.");
        }
        if (userRepository.existsByNickname(request.nickname())) {
            throw new IllegalStateException("이미 사용 중인 닉네임입니다.");
        }
        validateRequiredAgreements(request.agreements());

        User user = userRepository.save(User.builder()
                .email(normalizeEmail(request.email()))
                .password(passwordEncoder.encode(request.password()))
                .nickname(request.nickname())
                .emailVerifiedAt(verifiedAt)
                .build());

        userAgreementRepository.saveAll(toAgreements(user, request.agreements()));

        afterCommit(() -> emailVerificationService.consume(request.verificationToken()));
    }

    /**
     * 이메일 로그인.
     *
     * 순서가 곧 정책이다.
     *   1. 잠겨 있으면 비밀번호를 보지도 않고 429. 맞는 비밀번호여도 막는다 — 아니면 잠긴 동안에도
     *      "맞았는지"를 알 수 있어 잠금이 의미가 없다.
     *   2. 이메일이 없음·카카오 전용 회원(비밀번호 없음)·비밀번호 틀림은 모두 같은 401, 같은 횟수로 센다.
     *   3. 성공하면 그 계정의 실패 횟수만 지운다(IP 쪽은 남긴다, LoginAttemptRepository 참고).
     *
     * 주소는 대소문자를 무시하고 찾는다. 예전에 대문자가 섞인 채 가입한 회원도 소문자로 들어올 수 있다.
     */
    @Transactional(readOnly = true)
    public TokenResponse login(LoginRequest request, String ip) {
        String emailKey = emailHasher.hash(request.email());
        if (loginAttemptRepository.isLocked(emailKey, ip)) {
            throw new TooManyLoginAttemptsException(LOGIN_LOCKED);
        }

        Optional<User> matched = findLoginUser(request.email())
                .filter(User::hasPassword)
                .filter(user -> passwordEncoder.matches(request.password(), user.getPassword()));
        if (matched.isEmpty()) {
            loginAttemptRepository.recordFailure(emailKey, ip);
            throw new BadCredentialsException(LOGIN_FAILED);
        }

        loginAttemptRepository.clearEmailFailures(emailKey);
        return issueTokens(matched.get().getUserId());
    }

    /**
     * 대소문자만 다른 주소로 두 번 가입한 회원이 있을 수 있다(소문자로 저장하기 전 가입).
     * 그때는 어느 계정인지 정할 수 없으므로 입력한 표기와 정확히 같은 쪽만 받는다.
     */
    private Optional<User> findLoginUser(String rawEmail) {
        String email = rawEmail.trim();
        List<User> candidates = userRepository.findAllByEmailIgnoreCase(email);
        if (candidates.size() <= 1) {
            return candidates.stream().findFirst();
        }
        return candidates.stream().filter(user -> email.equals(user.getEmail())).findFirst();
    }

    /**
     * Refresh Token 회전(rotation): 쓰인 토큰은 즉시 폐기하고 새 쌍을 발급한다.
     * 탈취된 토큰이 나중에 재사용되면 이미 삭제된 상태라 통과하지 못한다.
     *
     * 회원이 탈퇴·해지로 사라졌으면 새 토큰을 주지 않는다. 탈퇴가 커밋 뒤에 refresh 를 지우므로
     * 그 사이에 들어온 요청, 또는 Redis 삭제가 실패해 남은 토큰이 여기로 온다.
     */
    public TokenResponse reissue(String refreshToken) {
        UUID userId = refreshTokenRepository.findUserId(refreshToken)
                .orElseThrow(() -> new BadCredentialsException("유효하지 않은 refresh token 입니다."));

        refreshTokenRepository.delete(refreshToken);
        if (!userRepository.existsById(userId)) {
            throw new BadCredentialsException("유효하지 않은 refresh token 입니다.");
        }
        return issueTokens(userId);
    }

    /**
     * Refresh Token은 삭제해 재발급을 막고, Access Token은 남은 만료 시간만큼
     * 블랙리스트에 올려 즉시 무효화한다. 둘 중 하나만 해서는 로그아웃이 완결되지 않는다.
     *
     * refresh 는 내 것일 때만 지운다. 남의 refresh 를 알게 된 사람이 자기 로그인으로
     * 그 사람을 로그아웃시키지 못하게 하려는 것이다. 내 것이 아니어도 응답은 똑같이 200 이다 —
     * 다르게 답하면 그 문자열이 살아 있는 refresh 인지 알려주게 된다.
     */
    public void logout(UUID userId, String accessToken, String refreshToken) {
        deleteIfOwned(userId, refreshToken);
        if (accessToken != null) {
            tokenBlacklistRepository.blacklist(accessToken, jwtProvider.getExpiresAt(accessToken));
        }
    }

    /**
     * 회원 수정. nickname은 항상 오고(변경이 없으면 기존 값), 비밀번호는
     * pastPassword / newPassword가 함께 왔을 때만 바꾼다.
     *
     * 비밀번호를 바꾸면 그 계정의 Refresh Token을 전부 폐기한다 —
     * 계정이 탈취된 상태에서 비밀번호만 바꾸면 공격자의 세션이 그대로 살아남기 때문이다.
     * 요청을 보낸 기기는 계속 쓸 수 있도록 새 토큰 쌍을 발급해 돌려준다.
     *
     * @return 새로 발급된 토큰 쌍
     */
    @Transactional
    public TokenResponse updateMe(UUID userId, String currentAccessToken, UserPatchRequest request) {
        if (request.hasPartialPasswordChange()) {
            throw new IllegalArgumentException("비밀번호를 변경하려면 기존 비밀번호와 새 비밀번호를 함께 보내야 합니다.");
        }

        User user = userRepository.findById(userId)
                .orElseThrow(() -> new BadCredentialsException("존재하지 않는 사용자입니다."));

        // 닉네임을 바꾸기 전에 막는다. 카카오 전용 회원은 바꿀 비밀번호가 없다.
        if (request.hasPasswordChange() && !user.hasPassword()) {
            throw new IllegalArgumentException("카카오로 가입한 계정은 비밀번호를 변경할 수 없습니다.");
        }

        if (!user.getNickname().equals(request.nickname())) {
            if (userRepository.existsByNickname(request.nickname())) {
                throw new IllegalStateException("이미 사용 중인 닉네임입니다.");
            }
            user.changeNickname(request.nickname());
        }

        if (request.hasPasswordChange()) {
            if (!passwordEncoder.matches(request.pastPassword(), user.getPassword())) {
                throw new IllegalArgumentException("기존 비밀번호가 올바르지 않습니다.");
            }
            user.changePassword(passwordEncoder.encode(request.newPassword()));

            refreshTokenRepository.deleteAllByUserId(userId);
            if (currentAccessToken != null) {
                tokenBlacklistRepository.blacklist(
                        currentAccessToken, jwtProvider.getExpiresAt(currentAccessToken));
            }
        } else if (request.hasRefreshToken()) {
            // 닉네임만 바꿔도 새 쌍을 주므로, 쓰던 refresh 를 지우지 않으면 수정할 때마다 하나씩 쌓인다.
            deleteIfOwned(userId, request.refreshToken());
        }
        return issueTokens(userId);
    }

    /** 이 회원의 refresh 일 때만 지운다. */
    private void deleteIfOwned(UUID userId, String refreshToken) {
        refreshTokenRepository.findUserId(refreshToken)
                .filter(userId::equals)
                .ifPresent(owner -> refreshTokenRepository.delete(refreshToken));
    }

    /** 저장용 정규화. 비교는 IgnoreCase 쿼리로 하고, 새로 넣는 값만 소문자로 맞춘다. */
    static String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    @Transactional(readOnly = true)
    public boolean isNicknameTaken(String nickname) {
        return userRepository.existsByNickname(nickname);
    }

    /** 로그인·가입 공용. 카카오 로그인(KakaoAuthService)도 같은 방식으로 토큰을 받는다. */
    TokenResponse issueTokens(UUID userId) {
        String accessToken = jwtProvider.createAccessToken(userId);
        String refreshToken = UUID.randomUUID().toString();
        refreshTokenRepository.save(refreshToken, userId);
        return new TokenResponse(accessToken, refreshToken);
    }

    private void afterCommit(Runnable action) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            action.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                action.run();
            }
        });
    }

    /** 로그인 실패 한도 초과 → 429. */
    public static class TooManyLoginAttemptsException extends RuntimeException {
        public TooManyLoginAttemptsException(String message) {
            super(message);
        }
    }

    /** 동의 내역 행. 이메일 가입과 카카오 가입이 같은 형식으로 남긴다. */
    static List<UserAgreement> toAgreements(User user, List<AgreementRequest> agreements) {
        return agreements.stream()
                .map(a -> UserAgreement.builder()
                        .user(user)
                        .termCode(a.termCode())
                        .agreed(a.agreed())
                        .build())
                .toList();
    }

    /** 필수 약관이 모두 동의(true) 상태로 넘어왔는지 확인한다. 카카오 가입도 AGE_14 까지 똑같이 받는다. */
    static void validateRequiredAgreements(List<AgreementRequest> agreements) {
        Map<TermCode, Boolean> agreed = agreements.stream()
                .collect(Collectors.toMap(AgreementRequest::termCode,
                        AgreementRequest::agreed,
                        (first, second) -> second));

        for (TermCode required : EnumSet.allOf(TermCode.class)) {
            if (!Boolean.TRUE.equals(agreed.get(required))) {
                throw new IllegalArgumentException("필수 약관에 동의해야 합니다: " + required);
            }
        }
    }
}
