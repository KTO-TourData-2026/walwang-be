package com.server.walwang_be.service;

import com.server.walwang_be.dto.CommentCreateResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import tools.jackson.databind.json.JsonMapper;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/** KAN-54 Idempotency-Key: 같은 키는 첫 응답을 돌려주고, 처리 중이면 409, 실패는 보관하지 않는다. */
class IdempotencyServiceTest {

    @SuppressWarnings("unchecked")
    private final ValueOperations<String, String> values = mock(ValueOperations.class);
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final IdempotencyService service = new IdempotencyService(redis, JsonMapper.builder().build());
    private final UUID userId = UUID.randomUUID();
    private final AtomicInteger calls = new AtomicInteger();

    @BeforeEach
    void setUp() {
        given(redis.opsForValue()).willReturn(values);
    }

    private ResponseEntity<CommentCreateResponse> action(UUID id) {
        calls.incrementAndGet();
        return ResponseEntity.status(HttpStatus.CREATED).body(new CommentCreateResponse(id));
    }

    @Test
    void 헤더가_없으면_그대로_처리한다() {
        service.execute(userId, "comment-create", null, CommentCreateResponse.class, () -> action(UUID.randomUUID()));
        assertThat(calls).hasValue(1);
        verify(redis, org.mockito.Mockito.never()).opsForValue();
    }

    @Test
    void 첫_요청은_처리하고_응답을_24시간_보관한다() {
        given(values.setIfAbsent(anyString(), eq(IdempotencyService.PENDING), any(java.time.Duration.class))).willReturn(true);
        UUID id = UUID.randomUUID();

        var response = service.execute(userId, "comment-create", "k1", CommentCreateResponse.class, () -> action(id));

        assertThat(response.getStatusCode().value()).isEqualTo(201);
        verify(values).set(anyString(), eq("201\n{\"commentId\":\"" + id + "\"}"), eq(IdempotencyService.RETENTION));
    }

    @Test
    void 같은_키로_다시_오면_처리하지_않고_첫_응답을_돌려준다() {
        UUID id = UUID.randomUUID();
        given(values.setIfAbsent(anyString(), eq(IdempotencyService.PENDING), any(java.time.Duration.class))).willReturn(false);
        given(values.get(anyString())).willReturn("201\n{\"commentId\":\"" + id + "\"}");

        var response = service.execute(userId, "comment-create", "k1", CommentCreateResponse.class,
                () -> action(UUID.randomUUID()));

        assertThat(calls).hasValue(0);
        assertThat(response.getStatusCode().value()).isEqualTo(201);
        assertThat(response.getBody()).isEqualTo(new CommentCreateResponse(id));
    }

    @Test
    void 처리_중이면_409() {
        given(values.setIfAbsent(anyString(), eq(IdempotencyService.PENDING), any(java.time.Duration.class))).willReturn(false);
        given(values.get(anyString())).willReturn(IdempotencyService.PENDING);

        assertThatThrownBy(() -> service.execute(userId, "comment-create", "k1", CommentCreateResponse.class,
                () -> action(UUID.randomUUID())))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void 실패하면_보관하지_않아_다시_시도할_수_있다() {
        given(values.setIfAbsent(anyString(), eq(IdempotencyService.PENDING), any(java.time.Duration.class))).willReturn(true);

        assertThatThrownBy(() -> service.execute(userId, "comment-create", "k1", CommentCreateResponse.class,
                () -> {
                    throw new RateLimitExceededException("429");
                }))
                .isInstanceOf(RateLimitExceededException.class);
        verify(redis).delete(anyString());
    }

    @Test
    void 키가_너무_길면_400() {
        assertThatThrownBy(() -> service.execute(userId, "comment-create", "x".repeat(101),
                CommentCreateResponse.class, () -> action(UUID.randomUUID())))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
