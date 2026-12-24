package com.server.walwang_be.entity;

import java.security.SecureRandom;

/**
 * 친구 코드 생성기 (투두메이트 방식).
 *
 * 8자리, 헷갈리는 글자(0·O, 1·I·L)를 뺀 대문자·숫자 31종이다 — 말로 불러주거나 손으로 옮겨
 * 적어도 틀리지 않게 하려는 것이다. 경우의 수가 약 8.5 × 10^11이라 무작위로 찍어 맞히기 어렵고,
 * 조회 API 는 요청 제한(429)을 함께 건다.
 *
 * 중복은 users.friend_code 의 unique 제약이 최종적으로 막는다. 회원 수 대비 충돌 확률은
 * 무시할 만하지만 0은 아니므로, 발급하는 쪽은 unique 위반 시 다시 만들어 저장해야 한다.
 *
 * 기존 회원 일괄 발급(db/schema-1222-features.sql)도 같은 문자 집합·길이를 쓴다.
 * 여기를 바꾸면 SQL 도 같이 바꿔야 한다.
 */
public final class FriendCode {

    public static final String ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
    public static final int LENGTH = 8;

    private static final SecureRandom RANDOM = new SecureRandom();

    private FriendCode() {
    }

    public static String generate() {
        StringBuilder sb = new StringBuilder(LENGTH);
        for (int i = 0; i < LENGTH; i++) {
            sb.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        }
        return sb.toString();
    }
}
