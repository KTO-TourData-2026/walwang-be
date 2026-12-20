package com.server.walwang_be.repo;

import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Repository;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

/**
 * 영수증 인증 토큰. 인증에 통과한 (유저, 가게) 조합을 30분간 기억한다.
 *
 * 값에 userId까지 담는 이유는 토큰이 새어 나갔을 때를 대비하기 위해서다 —
 * 남의 토큰을 주워도 자기 계정으로는 쓸 수 없다.
 */
@Repository
@RequiredArgsConstructor
public class ReceiptTokenRepository {

    private static final String KEY_PREFIX = "receipt:";
    /** 명세상 30분. 영수증을 찍고 리뷰를 쓰기에 충분하면서, 오래 재사용되지도 않는 길이다. */
    public static final Duration TTL = Duration.ofMinutes(30);

    private final StringRedisTemplate redisTemplate;

    public void save(String token, UUID userId, UUID storeId) {
        save(token, userId, storeId, null, null);
    }

    /**
     * 영수증 지문·이미지 해시를 토큰에 함께 싣는다 (KAN-52). 지문은 리뷰를 등록할 때 저장한다 —
     * 인증만 하고 리뷰를 쓰지 않으면 남기지 않는다. 둘 다 해시라 원문은 Redis 에도 없다.
     */
    public void save(String token, UUID userId, UUID storeId, String fingerprint, String imageHash) {
        redisTemplate.opsForValue().set(key(token),
                userId + ":" + storeId + ":" + orDash(fingerprint) + ":" + orDash(imageHash), TTL);
    }

    private static String orDash(String value) {
        return value == null || value.isBlank() ? "-" : value;
    }

    private static String fromDash(String value) {
        return value == null || "-".equals(value) ? null : value;
    }

    /** 토큰이 가리키는 (userId, storeId). 없거나 만료됐으면 비어 있다. */
    public Optional<Issued> find(String token) {
        String value = redisTemplate.opsForValue().get(key(token));
        if (value == null) {
            return Optional.empty();
        }
        // 배포 전에 발급된 토큰은 "userId:storeId" 두 칸이다. 그대로 읽는다.
        String[] parts = value.split(":");
        return Optional.of(new Issued(UUID.fromString(parts[0]), UUID.fromString(parts[1]),
                parts.length > 2 ? fromDash(parts[2]) : null,
                parts.length > 3 ? fromDash(parts[3]) : null));
    }

    /** 리뷰 등록에 쓴 토큰은 즉시 없앤다. 영수증 한 장에 리뷰 하나다. */
    public void delete(String token) {
        redisTemplate.delete(key(token));
    }

    /**
     * 토큰을 꺼내면서 지운다 (KAN-92). 동시에 두 요청이 와도 한쪽만 받는다.
     * 리뷰 등록이 롤백되면 restore 로 되돌려 다시 인증하지 않아도 되게 한다.
     */
    public Optional<Taken> take(String token) {
        Long ttlSeconds = redisTemplate.getExpire(key(token));
        String value = redisTemplate.opsForValue().getAndDelete(key(token));
        if (value == null) {
            return Optional.empty();
        }
        Duration remaining = (ttlSeconds == null || ttlSeconds <= 0) ? TTL : Duration.ofSeconds(ttlSeconds);
        return Optional.of(new Taken(value, remaining));
    }

    /** take 로 꺼낸 토큰을 남은 시간 그대로 되돌린다. 최소 1분은 남긴다. */
    public void restore(String token, Taken taken) {
        Duration ttl = taken.remaining().compareTo(Duration.ofMinutes(1)) < 0 ? Duration.ofMinutes(1) : taken.remaining();
        redisTemplate.opsForValue().set(key(token), taken.value(), ttl);
    }

    public record Taken(String value, Duration remaining) {
    }

    private String key(String token) {
        return KEY_PREFIX + token;
    }

    /** fingerprint·imageHash 는 없을 수 있다(OCR 이 4개 값을 주지 않았거나, 배포 전 토큰). */
    public record Issued(UUID userId, UUID storeId, String fingerprint, String imageHash) {

        public Issued(UUID userId, UUID storeId) {
            this(userId, storeId, null, null);
        }
    }
}
