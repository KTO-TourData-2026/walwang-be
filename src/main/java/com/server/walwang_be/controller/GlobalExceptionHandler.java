package com.server.walwang_be.controller;

import com.server.walwang_be.client.EmailSender;
import com.server.walwang_be.client.KakaoClient;
import com.server.walwang_be.client.ReceiptOcrClient;
import com.server.walwang_be.service.EmailSignupPolicy;
import com.server.walwang_be.service.EmailVerificationService;
import com.server.walwang_be.service.UserService;
import jakarta.validation.ConstraintViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.Map;
import java.util.NoSuchElementException;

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

    /** 카카오 로그인 시작 전(2026-12-22 이전) → 404. 아직 없는 기능으로 보인다. */
    @ExceptionHandler(EmailSignupPolicy.KakaoNotOpenException.class)
    public ResponseEntity<Map<String, String>> handleKakaoNotOpen(EmailSignupPolicy.KakaoNotOpenException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(Map.of("message", e.getMessage()));
    }

    /** 비밀번호 재설정 시작 전(2026-12-22 이전) → 404. */
    @ExceptionHandler(EmailSignupPolicy.PasswordResetNotOpenException.class)
    public ResponseEntity<Map<String, String>> handlePasswordResetNotOpen(EmailSignupPolicy.PasswordResetNotOpenException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(Map.of("message", e.getMessage()));
    }

    /** 이메일 신규 가입 종료(2026-12-22~) → 410. 다시 시도해도 소용없다는 뜻이라 4xx 중에서도 410이다. */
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
}
