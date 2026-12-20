package com.server.walwang_be.controller;

import com.server.walwang_be.client.EmailSender;
import com.server.walwang_be.client.KakaoClient;
import com.server.walwang_be.client.ReceiptOcrClient;
import com.server.walwang_be.client.TagParseClient;
import com.server.walwang_be.client.SupabaseStorageClient;
import com.server.walwang_be.service.EmailSignupPolicy;
import com.server.walwang_be.service.EmailVerificationService;
import com.server.walwang_be.service.ProfileService;
import com.server.walwang_be.service.RateLimitExceededException;
import com.server.walwang_be.service.UserService;
import jakarta.validation.ConstraintViolationException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.Map;
import java.util.NoSuchElementException;

/**
 * API 오류 응답. 어떤 오류든 본문은 {"message": "..."} 한 가지 모양이다(API 명세서 공통).
 *
 * 스프링이 기본으로 처리하던 오류(필수 파라미터 누락, 타입 오류, 413, 415, 405, 없는 경로)도 여기서 받는다 —
 * 그대로 두면 스프링 기본 형식({timestamp, status, error, path})으로 나가 앱이 message 를 읽지 못한다(KAN-91).
 *
 * 관리자 화면은 AdminExceptionHandler 가 먼저 받아 HTML 로 답한다.
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    /** 로그인 정보 불일치 → 401. */
    @ExceptionHandler(BadCredentialsException.class)
    public ResponseEntity<Map<String, String>> handleBadCredentials(BadCredentialsException e) {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(Map.of("message", e.getMessage()));
    }

    /** 이메일·닉네임 중복 → 409. */
    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<Map<String, String>> handleIllegalState(IllegalStateException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(Map.of("message", e.getMessage()));
    }

    /** 영수증 토큰 만료·불일치, 남의 리뷰 삭제 시도 등 → 403. */
    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<Map<String, String>> handleAccessDenied(AccessDeniedException e) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(Map.of("message", e.getMessage()));
    }

    /**
     * 영수증에서 글자를 읽지 못함 → 422.
     * 400과 나누는 이유는 대응이 다르기 때문이다 — 파일은 멀쩡하니 다시 찍으면 된다.
     */
    @ExceptionHandler(ReceiptOcrClient.OcrUnreadableException.class)
    public ResponseEntity<Map<String, String>> handleOcrUnreadable(ReceiptOcrClient.OcrUnreadableException e) {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT)
                .body(Map.of("message", e.getMessage()));
    }

    /** 자연어 검색: 문장에서 태그를 찾지 못함 → 422 (KAN-50). 문장은 응답·로그에 되비추지 않는다. */
    @ExceptionHandler(TagParseClient.UnparseableException.class)
    public ResponseEntity<Map<String, String>> handleTagUnparseable(TagParseClient.UnparseableException e) {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT)
                .body(Map.of("message", e.getMessage()));
    }

    /** 자연어 검색 AI 장애·미연결 → 503 (KAN-50). */
    @ExceptionHandler(TagParseClient.UnavailableException.class)
    public ResponseEntity<Map<String, String>> handleTagParseUnavailable(TagParseClient.UnavailableException e) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(Map.of("message", e.getMessage()));
    }

    /** OCR 서버 장애·타임아웃 → 503. 사용자 잘못이 아니라 잠시 후 재시도할 일이다. */
    @ExceptionHandler(ReceiptOcrClient.OcrUnavailableException.class)
    public ResponseEntity<Map<String, String>> handleOcrUnavailable(ReceiptOcrClient.OcrUnavailableException e) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(Map.of("message", "영수증 인증 서버가 응답하지 않습니다. 잠시 후 다시 시도해 주세요."));
    }

    /** 인증 메일 발송 한도 초과 → 429. */
    @ExceptionHandler(EmailVerificationService.TooManyRequestsException.class)
    public ResponseEntity<Map<String, String>> handleTooManyRequests(EmailVerificationService.TooManyRequestsException e) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .body(Map.of("message", e.getMessage()));
    }

    /** 회원별 요청 한도 초과(친구 코드 조회·친구 요청 등) → 429. */
    @ExceptionHandler(RateLimitExceededException.class)
    public ResponseEntity<Map<String, String>> handleRateLimit(RateLimitExceededException e) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .body(Map.of("message", e.getMessage()));
    }

    /** 로그인 실패 한도 초과 → 429. */
    @ExceptionHandler(UserService.TooManyLoginAttemptsException.class)
    public ResponseEntity<Map<String, String>> handleTooManyLoginAttempts(UserService.TooManyLoginAttemptsException e) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .body(Map.of("message", e.getMessage()));
    }

    /** 카카오 토큰 없음·만료·다른 앱 토큰 → 401. 앱은 카카오 로그인을 다시 띄운다. */
    @ExceptionHandler(KakaoClient.InvalidTokenException.class)
    public ResponseEntity<Map<String, String>> handleKakaoInvalidToken(KakaoClient.InvalidTokenException e) {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(Map.of("message", e.getMessage()));
    }

    /** 카카오 장애·시간 초과·설정 누락 → 503. */
    @ExceptionHandler(KakaoClient.UnavailableException.class)
    public ResponseEntity<Map<String, String>> handleKakaoUnavailable(KakaoClient.UnavailableException e) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(Map.of("message", e.getMessage()));
    }

    /** 카카오 로그인 시작 전(2026-12-24 이전) → 404. 아직 없는 기능으로 보인다. */
    @ExceptionHandler(EmailSignupPolicy.KakaoNotOpenException.class)
    public ResponseEntity<Map<String, String>> handleKakaoNotOpen(EmailSignupPolicy.KakaoNotOpenException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(Map.of("message", e.getMessage()));
    }

    /** 비밀번호 재설정 시작 전(2026-12-24 이전) → 404. */
    @ExceptionHandler(EmailSignupPolicy.PasswordResetNotOpenException.class)
    public ResponseEntity<Map<String, String>> handlePasswordResetNotOpen(EmailSignupPolicy.PasswordResetNotOpenException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(Map.of("message", e.getMessage()));
    }

    /** 이메일 신규 가입 종료(2026-12-24~) → 410. 다시 시도해도 소용없다는 뜻이라 4xx 중에서도 410이다. */
    @ExceptionHandler(EmailSignupPolicy.SignupClosedException.class)
    public ResponseEntity<Map<String, String>> handleSignupClosed(EmailSignupPolicy.SignupClosedException e) {
        return ResponseEntity.status(HttpStatus.GONE)
                .body(Map.of("message", e.getMessage()));
    }

    /**
     * 인증 메일 발송 실패 → 503. 사용자 잘못이 아니라 잠시 후 재시도할 일이다.
     * IllegalStateException으로 던지면 위의 409로 둔갑하므로 전용 예외를 쓴다.
     */
    @ExceptionHandler(EmailSender.MailUnavailableException.class)
    public ResponseEntity<Map<String, String>> handleMailUnavailable(EmailSender.MailUnavailableException e) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(Map.of("message", e.getMessage()));
    }

    /** 없는 가게·리뷰 등 대상이 존재하지 않음 → 404. */
    @ExceptionHandler(NoSuchElementException.class)
    public ResponseEntity<Map<String, String>> handleNotFound(NoSuchElementException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(Map.of("message", e.getMessage()));
    }

    /** 프로필 사진 15MB 초과 → 413. */
    @ExceptionHandler(ProfileService.ImageTooLargeException.class)
    public ResponseEntity<Map<String, String>> handleImageTooLarge(ProfileService.ImageTooLargeException e) {
        return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE)
                .body(Map.of("message", e.getMessage()));
    }

    /** 저장소 업로드 실패 → 503. 예전에는 409로 나갔다(KAN-91). */
    @ExceptionHandler(SupabaseStorageClient.StorageUnavailableException.class)
    public ResponseEntity<Map<String, String>> handleStorageUnavailable(SupabaseStorageClient.StorageUnavailableException e) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(Map.of("message", e.getMessage()));
    }

    /**
     * DB unique·FK 제약 위반 → 409. 같은 요청이 동시에 두 번 들어와 서비스의 사전 확인을 둘 다 통과한 경우다
     * (가입 버튼 두 번, 같은 리뷰 동시 신고, 같은 가게 동시 저장). 예전에는 500으로 나갔다(KAN-91).
     * 어느 제약인지는 이용자에게 알리지 않는다 — 제약 이름·SQL 이 응답에 섞이지 않게.
     */
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<Map<String, String>> handleDataIntegrity(DataIntegrityViolationException e) {
        log.warn("DB 제약 위반으로 요청을 거절했습니다 cause={}", e.getMostSpecificCause().getClass().getSimpleName());
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(Map.of("message", "이미 처리된 요청입니다. 화면을 새로 고친 뒤 다시 시도해 주세요."));
    }

    /** 필수 약관 미동의 등 → 400. */
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> handleIllegalArgument(IllegalArgumentException e) {
        return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
    }

    /** 본문 JSON 자체를 못 읽음(문법 오류·타입 불일치 등) → 400. */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, String>> handleUnreadableBody(HttpMessageNotReadableException e) {
        return ResponseEntity.badRequest().body(Map.of("message", "요청 본문을 읽을 수 없습니다."));
    }

    /** 본문(@Valid) 검증 실패 → 400. */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, String>> handleBodyValidation(MethodArgumentNotValidException e) {
        FieldError fieldError = e.getBindingResult().getFieldError();
        String message = fieldError != null ? fieldError.getDefaultMessage() : "잘못된 요청입니다.";
        return ResponseEntity.badRequest().body(Map.of("message", message));
    }

    /** 쿼리 파라미터(@Validated) 검증 실패 → 400. */
    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<Map<String, String>> handleParamValidation(ConstraintViolationException e) {
        return ResponseEntity.badRequest().body(Map.of("message", "잘못된 요청입니다."));
    }

    // ── 스프링이 기본 형식으로 내보내던 오류 (KAN-91) ──────────────────

    /** 필수 쿼리 파라미터 누락 → 400. 파라미터 이름은 API 명세에 있는 값이라 알려줘도 된다. */
    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<Map<String, String>> handleMissingParam(MissingServletRequestParameterException e) {
        return ResponseEntity.badRequest()
                .body(Map.of("message", "필수 파라미터가 없습니다: " + e.getParameterName()));
    }

    /** multipart 필수 파트 누락(예: 사진·영수증 파일) → 400. */
    @ExceptionHandler(MissingServletRequestPartException.class)
    public ResponseEntity<Map<String, String>> handleMissingPart(MissingServletRequestPartException e) {
        return ResponseEntity.badRequest()
                .body(Map.of("message", "필수 항목이 없습니다: " + e.getRequestPartName()));
    }

    /** 필수 헤더 누락 → 400. */
    @ExceptionHandler(MissingRequestHeaderException.class)
    public ResponseEntity<Map<String, String>> handleMissingHeader(MissingRequestHeaderException e) {
        return ResponseEntity.badRequest()
                .body(Map.of("message", "필수 헤더가 없습니다: " + e.getHeaderName()));
    }

    /** 경로·쿼리 값 타입 오류(UUID 자리에 아무 문자열, 숫자 자리에 글자 등) → 400. 넘어온 값은 응답에 싣지 않는다. */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Map<String, String>> handleTypeMismatch(MethodArgumentTypeMismatchException e) {
        return ResponseEntity.badRequest()
                .body(Map.of("message", "형식이 올바르지 않습니다: " + e.getName()));
    }

    /**
     * 업로드 크기 초과 → 413. 서블릿 multipart 한도에서 걸린 경우다.
     * 서비스가 직접 재는 15MB 검사보다 먼저 걸릴 수 있어 한도 숫자는 적지 않는다.
     */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<Map<String, String>> handleMaxUploadSize(MaxUploadSizeExceededException e) {
        return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE)
                .body(Map.of("message", "파일이 너무 큽니다."));
    }

    /** multipart 본문이 깨졌거나 multipart 가 아닌데 파일을 기대한 경우 → 400. */
    @ExceptionHandler(MultipartException.class)
    public ResponseEntity<Map<String, String>> handleMultipart(MultipartException e) {
        return ResponseEntity.badRequest().body(Map.of("message", "파일을 읽을 수 없습니다."));
    }

    /** 지원하지 않는 Content-Type → 415. */
    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<Map<String, String>> handleMediaType(HttpMediaTypeNotSupportedException e) {
        return ResponseEntity.status(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
                .body(Map.of("message", "지원하지 않는 요청 형식입니다."));
    }

    /** 지원하지 않는 HTTP 메서드 → 405. 허용 메서드는 Allow 헤더로 함께 준다. */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<Map<String, String>> handleMethodNotSupported(HttpRequestMethodNotSupportedException e) {
        var response = ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED);
        if (e.getSupportedHttpMethods() != null) {
            response.allow(e.getSupportedHttpMethods().toArray(org.springframework.http.HttpMethod[]::new));
        }
        return response.body(Map.of("message", "지원하지 않는 요청 방식입니다."));
    }

    /** 없는 경로 → 404. */
    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<Map<String, String>> handleNoResource(NoResourceFoundException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(Map.of("message", "요청한 주소를 찾을 수 없습니다."));
    }
}
