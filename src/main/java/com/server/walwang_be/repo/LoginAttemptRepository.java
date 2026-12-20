package com.server.walwang_be.repo;

import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Repository;

import java.time.Duration;

/**
 * 앱 로그인 실패 횟수 (POST /user/login → 429).
 *
 * 관리자 로그인(AdminLoginAttemptRepository)과 같은 방식이고 한도만 다르다(신규기능 정리 8장).
 *   - 이메일 10회 / 15분: 한 계정의 비밀번호를 맞히려는 시도를 막는다.
 *   - IP 50회 / 15분: 한 곳에서 이메일을 바꿔 가며 찌르는 시도를 막는다.
 *     통신사 NAT로 여러 사람이 한 IP를 쓸 수 있어 이메일 기준보다 넉넉히 둔다.
 *
 * 이메일은 원문이 아니라 EmailHasher 해시로 센다 — Redis 에 주소를 남기지 않는다.
 * 처리방침 12-24판 "로그인 시도 횟수 제한 기록"의 보유 기간이 이 WINDOW 다.
 */
@Repository
@RequiredArgsConstructor
public class LoginAttemptRepository {

    static final int MAX_FAILURES_PER_EMAIL = 10;
    static final int MAX_FAILURES_PER_IP = 50;
    /** 첫 실패부터 이 시간 동안 센다. 잠기면 이 창이 끝날 때까지 잠겨 있다. */
    static final Duration WINDOW = Duration.ofMinutes(15);

    private static final String EMAIL_KEY = "login:fail:email:";
    private static final String IP_KEY = "login:fail:ip:";

    private final StringRedisTemplate redisTemplate;

    public boolean isLocked(String emailHash, String ip) {
        return count(EMAIL_KEY + emailHash) >= MAX_FAILURES_PER_EMAIL
                || count(IP_KEY + ip) >= MAX_FAILURES_PER_IP;
    }

    public void recordFailure(String emailHash, String ip) {
        increment(EMAIL_KEY + emailHash);
        increment(IP_KEY + ip);
    }

    /**
     * 로그인에 성공하면 그 계정의 실패만 지운다. IP 쪽은 남긴다 —
     * 한 IP에서 여러 계정을 찌르다 하나를 맞혔다고 IP 기록까지 지워 주면 다시 처음부터 찌를 수 있다.
     */
    public void clearEmailFailures(String emailHash) {
        redisTemplate.delete(EMAIL_KEY + emailHash);
    }

    private long count(String key) {
        String value = redisTemplate.opsForValue().get(key);
        return value == null ? 0 : Long.parseLong(value);
    }

    private void increment(String key) {
        Long value = redisTemplate.opsForValue().increment(key);
        // 첫 실패에서만 만료를 건다. 매번 걸면 계속 찌르는 동안 창이 끝없이 밀린다.
        if (value != null && value == 1L) {
            redisTemplate.expire(key, WINDOW);
        }
    }
}
