package com.server.walwang_be.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * 중복 요청 방지 — Idempotency-Key (KAN-54, 아키텍처 설계 8장).
 *
 * 버튼 두 번 누르기·OkHttp 자동 재시도로 리뷰가 두 개 생기는 문제를 막는다.
 * 같은 회원이 같은 키로 같은 기능을 다시 부르면 처리하지 않고 첫 응답을 그대로 돌려준다.
 *
 * - 헤더가 없으면 그대로 처리한다(구버전 앱).
 * - 첫 요청이 아직 처리 중이면 409.
 * - 2xx 응답만 24시간 보관한다. 실패(4xx·5xx·예외)는 보관하지 않아 같은 키로 다시 시도할 수 있다.
 * - Redis 키에는 회원 ID 와 키의 해시만 넣는다. 보관하는 값은 응답 본문(JSON)이다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class IdempotencyService {

    public static final String HEADER = "Idempotency-Key";
    static final int KEY_MAX_LENGTH = 100;
    static final Duration RETENTION = Duration.ofHours(24);
    /** 처리 중 표시. 서버가 죽어 지우지 못해도 이 시간이 지나면 풀린다. 도장 생성(최대 8초)·OCR보다 넉넉히. */
    static final Duration IN_FLIGHT = Duration.ofSeconds(60);
    static final String PENDING = "PENDING";
    private static final String PREFIX = "idem:";

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    /**
     * @param scope  기능 이름 (review-create, course-save, comment-create, friend-request)
     * @param type   응답 본문 타입. 다시 돌려줄 때 이 타입으로 읽는다
     */
    public <T> ResponseEntity<T> execute(UUID userId, String scope, String idempotencyKey, Class<T> type,
                                         Supplier<ResponseEntity<T>> action) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            return action.get();
        }
        if (idempotencyKey.length() > KEY_MAX_LENGTH) {
            throw new IllegalArgumentException(HEADER + " 는 " + KEY_MAX_LENGTH + "자 이내여야 합니다.");
        }
        String redisKey = PREFIX + scope + ":" + userId + ":" + sha256(idempotencyKey.strip());

        Boolean first = redisTemplate.opsForValue().setIfAbsent(redisKey, PENDING, IN_FLIGHT);
        if (!Boolean.TRUE.equals(first)) {
            return replay(redisKey, type);
        }

        ResponseEntity<T> response;
        try {
            response = action.get();
        } catch (RuntimeException e) {
            redisTemplate.delete(redisKey);
            throw e;
        }
        if (response.getStatusCode().is2xxSuccessful()) {
            String body = response.getBody() == null ? "" : objectMapper.writeValueAsString(response.getBody());
            redisTemplate.opsForValue().set(redisKey, response.getStatusCode().value() + "\n" + body, RETENTION);
        } else {
            redisTemplate.delete(redisKey);
        }
        return response;
    }

    private <T> ResponseEntity<T> replay(String redisKey, Class<T> type) {
        String saved = redisTemplate.opsForValue().get(redisKey);
        if (saved == null || PENDING.equals(saved)) {
            // null: 방금 처리 중 표시가 풀렸다. 다시 보내면 된다.
            throw new IllegalStateException("같은 요청을 처리하고 있습니다. 잠시 후 다시 확인해 주세요.");
        }
        int newline = saved.indexOf('\n');
        int status = Integer.parseInt(saved.substring(0, newline));
        String body = saved.substring(newline + 1);
        return ResponseEntity.status(status).body(body.isEmpty() ? null : objectMapper.readValue(body, type));
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
