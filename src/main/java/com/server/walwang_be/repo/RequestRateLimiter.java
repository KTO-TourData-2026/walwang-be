package com.server.walwang_be.repo;

import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Repository;

import java.time.Duration;

/**
 * 회원별 요청 횟수 제한 (429). Redis 고정 창 카운터.
 *
 * 로그인 실패(LoginAttemptRepository)처럼 기능마다 따로 만들지 않고 여기 하나로 센다 —
 * 요청 제한 공통화(KAN-53)가 이 클래스를 그대로 쓴다.
 * 키에는 회원 식별자만 넣는다. 처리방침 12-22판 "요청 횟수 제한 기록"의 보유 기간(최대 24시간)을
 * 넘는 창은 쓰지 않는다.
 */
@Repository
@RequiredArgsConstructor
public class RequestRateLimiter {

    private static final String PREFIX = "rate:";
    private static final Duration MAX_WINDOW = Duration.ofHours(24);

    private final StringRedisTemplate redisTemplate;

    /**
     * 한도 안이면 한 번 세고 true, 이미 한도를 채웠으면 false.
     *
     * @param bucket  기능 이름 (예: friend-code)
     * @param subject 세는 대상 (회원 ID)
     */
    public boolean tryAcquire(String bucket, String subject, int limit, Duration window) {
        if (window.compareTo(MAX_WINDOW) > 0) {
            throw new IllegalArgumentException("요청 제한 창은 24시간을 넘을 수 없습니다.");
        }
        String key = PREFIX + bucket + ":" + subject;
        Long count = redisTemplate.opsForValue().increment(key);
        // 첫 요청에서만 만료를 건다. 매번 걸면 계속 요청하는 동안 창이 끝없이 밀린다.
        if (count != null && count == 1L) {
            redisTemplate.expire(key, window);
        }
        return count == null || count <= limit;
    }
}
