package com.server.walwang_be.controller;

import com.server.walwang_be.dto.LoginRequest;
import com.server.walwang_be.dto.CourseRenameRequest;
import com.server.walwang_be.dto.EmailVerificationConfirmRequest;
import com.server.walwang_be.dto.EmailVerificationConfirmResponse;
import com.server.walwang_be.dto.EmailVerificationSendRequest;
import com.server.walwang_be.dto.KakaoLoginRequest;
import com.server.walwang_be.dto.KakaoLoginResponse;
import com.server.walwang_be.dto.KakaoSignUpRequest;
import com.server.walwang_be.dto.MyReviewResponse;
import com.server.walwang_be.dto.PassportDetailResponse;
import com.server.walwang_be.dto.PassportSummaryResponse;
import com.server.walwang_be.dto.DiaryRequest;
import com.server.walwang_be.dto.StampStatusResponse;
import com.server.walwang_be.dto.PasswordResetConfirmRequest;
import com.server.walwang_be.dto.PasswordResetSendRequest;
import com.server.walwang_be.dto.ProfileImageResponse;
import com.server.walwang_be.dto.ProfileSettingsRequest;
import com.server.walwang_be.dto.RefreshTokenResponse;
import com.server.walwang_be.dto.SignUpRequest;
import com.server.walwang_be.dto.TokenRequest;
import com.server.walwang_be.dto.TokenResponse;
import com.server.walwang_be.dto.SavedCourseListResponse;
import com.server.walwang_be.dto.StoreCardResponse;
import com.server.walwang_be.dto.UserPatchRequest;
import com.server.walwang_be.dto.UserProfileResponse;
import com.server.walwang_be.entity.WithdrawalReason;
import com.server.walwang_be.security.BearerTokenResolver;
import com.server.walwang_be.security.ClientIpResolver;
import com.server.walwang_be.service.CourseService;
import com.server.walwang_be.service.EmailVerificationService;
import com.server.walwang_be.service.KakaoAuthService;
import com.server.walwang_be.service.KakaoLinkService;
import com.server.walwang_be.service.PassportService;
import com.server.walwang_be.service.PasswordResetService;
import com.server.walwang_be.service.ProfileService;
import com.server.walwang_be.service.StoreService;
import com.server.walwang_be.service.UserService;
import com.server.walwang_be.service.UserWithdrawalService;
import io.swagger.v3.oas.annotations.Parameter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/user")
@RequiredArgsConstructor
@Validated
public class UserController {

    private final UserService userService;
    private final EmailVerificationService emailVerificationService;
    private final ClientIpResolver clientIpResolver;
    private final UserWithdrawalService userWithdrawalService;
    private final PassportService passportService;
    private final StoreService storeService;
    private final CourseService courseService;
    private final KakaoAuthService kakaoAuthService;
    private final PasswordResetService passwordResetService;
    private final KakaoLinkService kakaoLinkService;
    private final ProfileService profileService;

    /**
     * 가입 인증 코드 발송.
     * 가입됐거나 차단된 주소면 409(한 문장으로 답한다), 한도 초과면 429, 발송 실패면 503.
     * 2026-12-24부터는 410(이메일 가입 종료).
     */
    @PostMapping("/email-verification/send")
    public ResponseEntity<Void> sendVerificationCode(
            @Valid @RequestBody EmailVerificationSendRequest request,
            HttpServletRequest httpRequest) {
        emailVerificationService.sendCode(request.email(), clientIpResolver.resolve(httpRequest));
        return ResponseEntity.ok().build();
    }

    /** 인증 코드 확인. 맞으면 가입에 쓸 토큰을 준다. 틀리거나 만료됐으면 400. */
    @PostMapping("/email-verification/confirm")
    public ResponseEntity<EmailVerificationConfirmResponse> confirmVerificationCode(
            @Valid @RequestBody EmailVerificationConfirmRequest request) {
        return ResponseEntity.ok(new EmailVerificationConfirmResponse(
                emailVerificationService.confirm(request.email(), request.code())));
    }

    /** 인증 토큰이 없거나 이 주소의 것이 아니면 403. 2026-12-24부터는 410(이메일 가입 종료). */
    @PostMapping("/signUp")
    public ResponseEntity<Void> signUp(@Valid @RequestBody SignUpRequest request) {
        userService.signUp(request);
        return ResponseEntity.ok().build();
    }

    /**
     * 비밀번호 재설정 코드 요청(이메일 회원). 가입 여부와 상관없이 200 — 없는 주소라도 같은 답이다.
     * 한도 초과 429(주소 1분 1회·1시간 5회, IP 1시간 20회), 2026-12-24 전 404.
     */
    @PostMapping("/password-reset/send")
    public ResponseEntity<Void> sendPasswordResetCode(
            @Valid @RequestBody PasswordResetSendRequest request,
            HttpServletRequest httpRequest) {
        passwordResetService.sendCode(request.email(), clientIpResolver.resolve(httpRequest));
        return ResponseEntity.ok().build();
    }

    /**
     * 코드 확인 + 새 비밀번호. 성공하면 모든 기기에서 로그아웃되고 새 비밀번호로 다시 로그인한다.
     * 코드 불일치·만료·횟수 초과 400, 2026-12-24 전 404.
     */
    @PostMapping("/password-reset/confirm")
    public ResponseEntity<Void> confirmPasswordReset(@Valid @RequestBody PasswordResetConfirmRequest request) {
        passwordResetService.confirm(request.email(), request.code(), request.newPassword());
        return ResponseEntity.ok().build();
    }

    /**
     * 카카오 로그인. 카카오 전용 회원, 카카오를 연동한 이메일 회원 모두 여기로 들어온다.
     *
     * LOGIN 이면 Authorization 헤더(access) + 본문 refreshToken, 처음 보는 카카오 계정이면
     * SIGNUP_REQUIRED + signupToken(10분).
     * 401 카카오 토큰 오류·다른 앱 토큰 / 409 같은 이메일의 이메일 회원 있음·가입 불가 계정
     * / 503 카카오 장애 / 404 2026-12-24 전(아직 열지 않음)
     */
    @PostMapping("/oauth/kakao")
    public ResponseEntity<KakaoLoginResponse> kakaoLogin(@Valid @RequestBody KakaoLoginRequest request) {
        KakaoAuthService.LoginOutcome outcome = kakaoAuthService.login(request.kakaoAccessToken());
        if (outcome.tokens() == null) {
            return ResponseEntity.ok(KakaoLoginResponse.signupRequired(outcome.signupToken()));
        }
        return ResponseEntity.ok()
                .header(HttpHeaders.AUTHORIZATION, BearerTokenResolver.PREFIX + outcome.tokens().accessToken())
                .body(KakaoLoginResponse.login(outcome.tokens().refreshToken()));
    }

    /**
     * 여권·일기 공개 범위(KAN-41). PUBLIC | FRIENDS | PRIVATE, 기본 PRIVATE.
     * 리뷰·리뷰 목록·닉네임·프로필 사진은 이 값과 상관없이 보인다.
     */
    @PatchMapping("/me/settings")
    public ResponseEntity<Void> updateSettings(
            @AuthenticationPrincipal UUID userId,
            @Valid @RequestBody ProfileSettingsRequest request) {
        profileService.changeVisibility(userId, request.profileVisibility());
        return ResponseEntity.ok().build();
    }

    /**
     * 프로필 사진 등록·변경(KAN-41). multipart image: JPEG/PNG, 15MB.
     * EXIF(GPS 등)를 지우고 긴 변 512px JPEG 로 저장한다. 400 형식 / 413 크기 / 503 저장소 장애
     */
    @PutMapping(value = "/me/profile-image", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ProfileImageResponse> changeProfileImage(
            @AuthenticationPrincipal UUID userId,
            @RequestPart("image") MultipartFile image) {
        return ResponseEntity.ok(new ProfileImageResponse(profileService.changeProfileImage(userId, image)));
    }

    /** 프로필 사진 삭제(KAN-41). 저장소 파일까지 지우고 기본 이미지로. 사진이 없어도 200. */
    @DeleteMapping("/me/profile-image")
    public ResponseEntity<Void> removeProfileImage(@AuthenticationPrincipal UUID userId) {
        profileService.removeProfileImage(userId);
        return ResponseEntity.ok().build();
    }

    /**
     * 기존 이메일 회원 카카오 연동(KAN-34). 이후 카카오로도 로그인할 수 있다.
     * 400 카카오 전용 회원 / 401 카카오 토큰 오류 / 409 이미 연동됨·다른 회원에 연결된 카카오 계정
     * / 503 카카오 장애 / 404 2026-12-24 전
     */
    @PostMapping("/me/social/kakao")
    public ResponseEntity<Void> linkKakao(
            @AuthenticationPrincipal UUID userId,
            @Valid @RequestBody KakaoLoginRequest request) {
        kakaoLinkService.link(userId, request.kakaoAccessToken());
        return ResponseEntity.ok().build();
    }

    /**
     * 카카오 연동 해제(KAN-34, 이메일 회원만). 이메일 로그인은 그대로다. 서버가 카카오 연결 끊기를 부른다.
     * 연동이 없어도 200. 400 카카오 전용 회원("탈퇴를 이용해 주세요") / 503 카카오 장애
     */
    @DeleteMapping("/me/social/kakao")
    public ResponseEntity<Void> unlinkKakao(@AuthenticationPrincipal UUID userId) {
        kakaoLinkService.unlink(userId);
        return ResponseEntity.ok().build();
    }

    /**
     * 카카오 연결 끊기 웹훅(KAN-35). 카카오 서버가 GET 또는 POST(쿼리·form)로 부른다.
     * Authorization: KakaoAK {어드민 키} 와 app_id 로 카카오가 보낸 것인지 확인한다(JWT 아님).
     * 확인되면 처리와 상관없이 바로 200 — 카카오는 3초 안에 200을 받아야 하고, 실패가 쌓이면 웹훅을 끈다.
     */
    @RequestMapping(value = "/oauth/kakao/unlink-callback", method = {RequestMethod.GET, RequestMethod.POST})
    public ResponseEntity<Void> kakaoUnlinkCallback(
            @Parameter(hidden = true) @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "app_id", required = false) String appId,
            @RequestParam(value = "user_id", required = false) String kakaoUserId,
            @RequestParam(value = "referrer_type", required = false) String referrerType) {
        boolean accepted = kakaoLinkService.acceptUnlinkCallback(authorization, appId, kakaoUserId, referrerType);
        return accepted ? ResponseEntity.ok().build() : ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
    }

    /**
     * 카카오 가입. 성공하면 로그인과 같은 응답(Authorization 헤더 + 본문 refreshToken).
     * 403 signupToken 만료 / 409 닉네임 중복·이미 가입됨 / 400 필수 약관 미동의
     */
    @PostMapping("/oauth/kakao/signUp")
    public ResponseEntity<RefreshTokenResponse> kakaoSignUp(@Valid @RequestBody KakaoSignUpRequest request) {
        return toTokenResponse(kakaoAuthService.signUp(request));
    }

    /**
     * 성공 시 200 + Authorization 헤더(access) + 본문 {refreshToken}.
     * 이메일·비밀번호가 틀리면 401, 실패가 쌓여 잠기면 429(이메일 10회·IP 50회 / 15분).
     */
    @PostMapping("/login")
    public ResponseEntity<RefreshTokenResponse> login(
            @Valid @RequestBody LoginRequest request,
            HttpServletRequest httpRequest) {
        return toTokenResponse(userService.login(request, clientIpResolver.resolve(httpRequest)));
    }

    /** 만료된 access로도 호출할 수 있어야 하므로 인증을 걸지 않는다. */
    @PostMapping("/reissue")
    public ResponseEntity<RefreshTokenResponse> reissue(@Valid @RequestBody TokenRequest request) {
        return toTokenResponse(userService.reissue(request.refreshToken()));
    }

    /** 중복 없으면 200, 중복이면 409. */
    @GetMapping("/check-nickname")
    public ResponseEntity<Void> checkNickname(@RequestParam @NotBlank String nickname) {
        return userService.isNicknameTaken(nickname)
                ? ResponseEntity.status(HttpStatus.CONFLICT).build()
                : ResponseEntity.ok().build();
    }

    /** 본문의 refresh 가 내 것이 아니면 지우지 않는다. 응답은 언제나 200. */
    @PostMapping("/logout")
    public ResponseEntity<Void> logout(
            @AuthenticationPrincipal UUID userId,
            @Parameter(hidden = true) @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization,
            @Valid @RequestBody TokenRequest request) {
        userService.logout(userId, BearerTokenResolver.resolve(authorization), request.refreshToken());
        return ResponseEntity.ok().build();
    }

    /**
     * 회원 수정. 인증이 필요하며, userId는 Access Token의 sub에서 온다.
     * 미인증이면 여기까지 오지 않고 JwtAuthenticationEntryPoint가 401을 낸다.
     *
     * 응답으로 항상 새 토큰 쌍을 준다 — 비밀번호를 바꾸면 기존 토큰이 모두 폐기되므로
     * 앱은 응답의 토큰으로 갈아끼우기만 하면 된다. 본문에 쓰던 refreshToken 을 함께 보내면 그것을 폐기한다.
     * 카카오 전용 회원이 비밀번호를 바꾸려 하면 400.
     */
    @PatchMapping("/me")
    public ResponseEntity<RefreshTokenResponse> updateMe(
            @AuthenticationPrincipal UUID userId,
            @Parameter(hidden = true) @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization,
            @Valid @RequestBody UserPatchRequest request) {
        TokenResponse tokens = userService.updateMe(
                userId, BearerTokenResolver.resolve(authorization), request);
        return toTokenResponse(tokens);
    }

    /**
     * 회원 탈퇴. 작성한 리뷰·저장한 가게·코스가 함께 사라지고,
     * 쓰던 토큰도 즉시 무효화된다. 되돌릴 수 없다.
     *
     * 본인이 스스로 하는 탈퇴라 사유는 언제나 SELF다 — 받지 않는다.
     * 약관 위반 해지(TERMINATED)는 본인이 요청할 수 있는 것이 아니다.
     */
    @DeleteMapping("/me")
    public ResponseEntity<Void> withdraw(
            @AuthenticationPrincipal UUID userId,
            @Parameter(hidden = true) @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization) {
        userWithdrawalService.withdraw(
                userId, BearerTokenResolver.resolve(authorization), WithdrawalReason.SELF);
        return ResponseEntity.ok().build();
    }

    /**
     * 마이 화면. 닉네임과 함께 리뷰 수·모은 도장 수·저장 장소 수가 나간다.
     *
     * demo는 저장 장소 수에만 걸린다 — 저장 목록만 축을 가르기 때문이다.
     * 리뷰 수·도장 수는 각 목록처럼 시연 쪽까지 함께 센다.
     */
    @GetMapping("/me")
    public ResponseEntity<UserProfileResponse> findMe(
            @AuthenticationPrincipal UUID userId,
            @RequestParam(defaultValue = "false") boolean demo) {
        return ResponseEntity.ok(userService.findMe(userId, demo));
    }

    /**
     * 내가 쓴 리뷰 목록. 최신순. 시연 리뷰도 함께 나간다.
     * demo는 목록을 거르지 않고 가게 이름(가명)에만 쓴다.
     */
    @GetMapping("/me/reviews")
    public ResponseEntity<List<MyReviewResponse>> findMyReviews(
            @AuthenticationPrincipal UUID userId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @RequestParam(defaultValue = "false") boolean demo) {
        return ResponseEntity.ok(userService.findMyReviews(userId, page, size, demo));
    }

    /** 내가 저장한 가게 목록. 최근에 저장한 것부터. */
    @GetMapping("/store")
    public ResponseEntity<List<StoreCardResponse>> findSavedStores(
            @AuthenticationPrincipal UUID userId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @RequestParam(defaultValue = "false") boolean demo) {
        return ResponseEntity.ok(storeService.findSavedStores(userId, page, size, demo));
    }

    /** 저장한 코스 목록. 카드에 필요한 것만 담고 경로선은 빼서 내려준다. */
    @GetMapping("/me/saved-courses")
    public ResponseEntity<SavedCourseListResponse> findMySavedCourses(
            @AuthenticationPrincipal UUID userId,
            @RequestParam(defaultValue = "false") boolean demo) {
        return ResponseEntity.ok(new SavedCourseListResponse(
                courseService.findMyCourses(userId, demo)));
    }

    /** 저장한 코스 제목 수정. 남의 코스면 403, 없으면 404. */
    @PatchMapping("/me/saved-courses/{courseId}")
    public ResponseEntity<Void> renameSavedCourse(
            @AuthenticationPrincipal UUID userId,
            @PathVariable UUID courseId,
            @Valid @RequestBody CourseRenameRequest request) {
        courseService.rename(userId, courseId, request.title());
        return ResponseEntity.ok().build();
    }

    /**
     * 여권 미리보기. 최신 도장부터. 시연 도장과 실제 도장이 함께 나간다.
     *
     * demo는 받기만 하고 쓰지 않는다. 배포된 앱이 계속 붙여 보내므로 파라미터를 빼면
     * 요청이 깨질 수 있어 남겨 둔다. 앱이 더 이상 보내지 않게 되면 지워도 된다.
     */
    @GetMapping("/me/passport")
    public ResponseEntity<List<PassportSummaryResponse>> findMyPassport(
            @AuthenticationPrincipal UUID userId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "10") @Min(1) @Max(10) int size,
            @RequestParam(defaultValue = "false") boolean demo) {
        return ResponseEntity.ok(passportService.findMine(userId, page, size));
    }

    /** 여권 도장 상세. 남의 여권이면 403. 축으로는 끊지 않는다 — demo는 가게 이름에만 쓴다. */
    @GetMapping("/me/passport/{passportId}")
    public ResponseEntity<PassportDetailResponse> findMyPassportDetail(
            @AuthenticationPrincipal UUID userId,
            @PathVariable UUID passportId,
            @RequestParam(defaultValue = "false") boolean demo) {
        return ResponseEntity.ok(passportService.findOne(userId, passportId, demo));
    }

    /** 일기 쓰기·고치기 (KAN-45). 200자, 빈 글 400. 남의 도장 403 / 없음 404 */
    @PutMapping("/me/passport/{passportId}/diary")
    public ResponseEntity<Void> writeDiary(
            @AuthenticationPrincipal UUID userId,
            @PathVariable UUID passportId,
            @Valid @RequestBody DiaryRequest request) {
        passportService.writeDiary(userId, passportId, request.content());
        return ResponseEntity.ok().build();
    }

    /** 일기 지우기 (KAN-45). 없어도 200. */
    @DeleteMapping("/me/passport/{passportId}/diary")
    public ResponseEntity<Void> deleteDiary(
            @AuthenticationPrincipal UUID userId,
            @PathVariable UUID passportId) {
        passportService.deleteDiary(userId, passportId);
        return ResponseEntity.ok().build();
    }

    /** 도장 생성 상태 (KAN-45). 리뷰 작성 직후 PENDING 이면 앱이 몇 초 간격으로 부른다. */
    @GetMapping("/me/passport/{passportId}/stamp")
    public ResponseEntity<StampStatusResponse> findStampStatus(
            @AuthenticationPrincipal UUID userId,
            @PathVariable UUID passportId) {
        return ResponseEntity.ok(passportService.findStampStatus(userId, passportId));
    }

    private ResponseEntity<RefreshTokenResponse> toTokenResponse(TokenResponse tokens) {
        return ResponseEntity.ok()
                .header(HttpHeaders.AUTHORIZATION, BearerTokenResolver.PREFIX + tokens.accessToken())
                .body(new RefreshTokenResponse(tokens.refreshToken()));
    }
}
