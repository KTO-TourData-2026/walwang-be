package com.server.walwang_be.repo;

import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Repository;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

/**
 * 카카오 가입 대기 토큰 (signupToken).
 *
 * 카카오 로그인에서 처음 보는 회원이면 닉네임·약관 동의 화면으로 보내야 하는데, 그동안 카카오 회원번호를
 * 앱에 들고 있게 하면 앱이 아무 번호나 보내 남의 카카오 계정으로 가입할 수 있다. 그래서 서버가 번호를
 * 잠깐 맡아 두고 앱에는 추측할 수 없는 토큰만 준다.
 *
 * 10분: 닉네임 입력·약관 동의만 하면 되는 화면이라 충분하고, 만료돼도 카카오 로그인을 다시 누르면 된다.
 * 회원번호를 임시로 갖고 있는 시간이 짧을수록 좋다(처리방침 검토메모 2장 결정 6).
 *
 * 값: "{카카오 회원번호}\n{저장해도 되는 이메일 또는 빈 문자열}"
 */
@Repository
@RequiredArgsConstructor
public class KakaoSignupTokenRepository {

    public static final Duration TTL = Duration.ofMinutes(10);
    private static final String PREFIX = "kakao:signup:";

    private final StringRedisTemplate redisTemplate;

    public String issue(String providerUserId, String email) {
        String token = UUID.randomUUID().toString();
        String value = providerUserId + "\n" + (email == null ? "" : email);
        redisTemplate.opsForValue().set(PREFIX + token, value, TTL);
        return token;
    }

    public Optional<Ticket> find(String token) {
        String value = redisTemplate.opsForValue().get(PREFIX + token);
        if (value == null) {
            return Optional.empty();
        }
        int split = value.indexOf('\n');
        String providerUserId = split < 0 ? value : value.substring(0, split);
        String email = split < 0 ? "" : value.substring(split + 1);
        return Optional.of(new Ticket(providerUserId, email.isEmpty() ? null : email));
    }

    /** 가입이 커밋된 뒤에 지운다. 가입이 실패하면 남겨 두어 닉네임만 고쳐 다시 보낼 수 있게. */
    public void delete(String token) {
        redisTemplate.delete(PREFIX + token);
    }

    public record Ticket(String providerUserId, String email) {
    }
}
