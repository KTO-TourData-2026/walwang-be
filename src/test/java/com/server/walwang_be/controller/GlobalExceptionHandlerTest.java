package com.server.walwang_be.controller;

import com.server.walwang_be.client.SupabaseStorageClient;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 오류 응답 모양 (KAN-91). 상태 코드와 본문이 {"message"} 하나뿐인지만 본다.
 * 스프링 MVC 를 띄우지 않고 처리기 메서드를 바로 부른다.
 */
class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void 저장소_업로드_실패는_409가_아니라_503() {
        ResponseEntity<Map<String, String>> response = handler.handleStorageUnavailable(
                new SupabaseStorageClient.StorageUnavailableException("사진을 저장하지 못했습니다.", null));

        assertMessageOnly(response, HttpStatus.SERVICE_UNAVAILABLE);
    }

    @Test
    void DB_제약_위반은_500이_아니라_409이고_제약_이름이_새지_않는다() {
        ResponseEntity<Map<String, String>> response = handler.handleDataIntegrity(
                new DataIntegrityViolationException("duplicate key value violates unique constraint \"uk_users_nickname\"",
                        new SQLException("uk_users_nickname")));

        assertMessageOnly(response, HttpStatus.CONFLICT);
        assertThat(response.getBody().get("message")).doesNotContain("uk_").doesNotContain("constraint");
    }

    @Test
    void 필수_파라미터_누락은_400() {
        ResponseEntity<Map<String, String>> response = handler.handleMissingParam(
                new MissingServletRequestParameterException("lat", "double"));

        assertMessageOnly(response, HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().get("message")).contains("lat");
    }

    @Test
    void 필수_파일_누락은_400() {
        assertMessageOnly(handler.handleMissingPart(new MissingServletRequestPartException("receipt")),
                HttpStatus.BAD_REQUEST);
    }

    @Test
    void 업로드_크기_초과는_413() {
        assertMessageOnly(handler.handleMaxUploadSize(new MaxUploadSizeExceededException(15L * 1024 * 1024)),
                HttpStatus.CONTENT_TOO_LARGE);
    }

    @Test
    void 지원하지_않는_형식은_415() {
        assertMessageOnly(handler.handleMediaType(new HttpMediaTypeNotSupportedException("text/plain")),
                HttpStatus.UNSUPPORTED_MEDIA_TYPE);
    }

    @Test
    void 지원하지_않는_메서드는_405이고_Allow_헤더를_준다() {
        ResponseEntity<Map<String, String>> response = handler.handleMethodNotSupported(
                new HttpRequestMethodNotSupportedException("GET", List.of("POST")));

        assertMessageOnly(response, HttpStatus.METHOD_NOT_ALLOWED);
        assertThat(response.getHeaders().getAllow()).containsExactly(HttpMethod.POST);
    }

    private static void assertMessageOnly(ResponseEntity<Map<String, String>> response, HttpStatus status) {
        assertThat(response.getStatusCode()).isEqualTo(status);
        assertThat(response.getBody()).containsOnlyKeys("message");
        assertThat(response.getBody().get("message")).isNotBlank();
    }
}
