package com.server.walwang_be.repo;

import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Repository;

import java.time.Duration;
import java.util.Optional;

/**
 * 비밀번호 재설정(KAN-37)의 임시 상태. 가입 인증(EmailVerificationRepository)과 키를 나눈다 —
 * 한쪽 요청이 다른 쪽 쿨다운·한도를 쓰지 않게.
 *
 *   pw_reset:code:{h}      -> 6자리 코드        10분. 개인정보 처리방침 12-24판에 적힌 유효시간이다.
 *   pw_reset:attempts:{h}  -> 검증 시도 횟수    새 코드를 보내면 지운다.
 *   pw_reset:cooldown:{h}  -> "1"               1분.
 *   pw_reset:hourly:{h}    -> 요청 횟수         첫 요청부터 1시간.
 *   pw_reset:ip:{ip}       -> 요청 횟수         첫 요청부터 1시간.
 *
 * {h}는 EmailHasher 해시. 주소 원문을 키에 남기지 않는다.
 * 횟수 기록은 처리방침 "요청 횟수 제한 기록(최대 24시간)" 안에 든다.
 */
@Repository
@RequiredArgsConstructor
public class PasswordResetRepository {

    /** 재설정 코드 유효시간. 처리방침 12-24판 4조에 10분으로 적혀 있다 — 바꾸면 방침과 메일 본문도 바꿔야 한다. */
    public static final Duration CODE_TTL = Duration.ofMinutes(10);
    static final Duration COOLDOWN = Duration.ofMinutes(1);
    static final Duration REQUEST_WINDOW = Duration.ofHours(1);

    private static final String CODE_KEY = "pw_reset:code:";
    private static final String ATTEMPTS_KEY = "pw_reset:attempts:";
    private static final String COOLDOWN_KEY = "pw_reset:cooldown:";
    private static final String HOURLY_KEY = "pw_reset:hourly:";
    private static final String IP_KEY = "pw_reset:ip:";

    private final StringRedisTemplate redisTemplate;

    /** SET NX 한 번으로 확인과 표시를 같이 한다. 이미 걸려 있으면 false. */
    public boolean tryStartCooldown(String emailHash) {
        return Boolean.TRUE.equals(redisTemplate.opsForValue()
                .setIfAbsent(COOLDOWN_KEY + emailHash, "1", COOLDOWN));
    }

    public void clearCooldown(String emailHash) {
        redisTemplate.delete(COOLDOWN_KEY + emailHash);
    }

    public long countRequest(String emailHash) {
        return increment(HOURLY_KEY + emailHash, REQUEST_WINDOW);
    }

    public long countIpRequest(String ip) {
        return increment(IP_KEY + ip, REQUEST_WINDOW);
    }

    /** 새 코드. 이전 코드는 덮여 무효가 되고 시도 횟수도 새로 센다. */
    public void saveCode(String emailHash, String code) {
        redisTemplate.opsForValue().set(CODE_KEY + emailHash, code, CODE_TTL);
        redisTemplate.delete(ATTEMPTS_KEY + emailHash);
    }

    public Optional<String> findCode(String emailHash) {
        return Optional.ofNullable(redisTemplate.opsForValue().get(CODE_KEY + emailHash));
    }

    public long countAttempt(String emailHash) {
        return increment(ATTEMPTS_KEY + emailHash, CODE_TTL);
    }

    /** 재설정이 끝나거나 시도를 다 쓰면 지운다 — 처리방침 "재설정이 완료되면 즉시 파기". */
    public void deleteCode(String emailHash) {
        redisTemplate.delete(CODE_KEY + emailHash);
        redisTemplate.delete(ATTEMPTS_KEY + emailHash);
    }

    private long increment(String key, Duration window) {
        Long value = redisTemplate.opsForValue().increment(key);
        if (value != null && value == 1L) {
            redisTemplate.expire(key, window);
        }
        return value == null ? 0 : value;
    }
}
