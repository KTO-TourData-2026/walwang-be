package com.server.walwang_be.client;

import java.util.Optional;

/**
 * 카카오 사용자 토큰으로 부르는 API (kapi.kakao.com).
 *
 * 두 호출 모두 사용자의 카카오 Access Token(Authorization: Bearer)만 쓰고 앱 키는 쓰지 않는다.
 * 카카오 토큰은 확인에만 쓰고 저장하지 않는다(처리방침 12-22판).
 *
 * 테스트·카카오 앱 초대 전에는 이 인터페이스를 목으로 바꿔 끼운다.
 */
public interface KakaoClient {

    /** GET /v1/user/access_token_info — 토큰이 살아 있는지, 어느 앱에서 발급됐는지. */
    TokenInfo tokenInfo(String kakaoAccessToken);

    /** GET /v2/user/me — 회원번호와 (동의했다면) 이메일. */
    KakaoUser me(String kakaoAccessToken);

    /**
     * POST /v1/user/unlink (어드민 키) — 우리 서버가 직접 연결을 끊는다. 사용자 카카오 토큰은 저장하지 않으므로
     * 어드민 키 + 회원번호(target_id_type=user_id)로 부른다. 이렇게 끊으면 연결 끊기 웹훅은 오지 않는다.
     *
     * @throws AlreadyUnlinkedException 카카오 쪽에서 이미 끊긴 회원(4xx) — 부르는 쪽은 성공으로 본다
     * @throws UnavailableException     카카오 장애·시간 초과·어드민 키 없음
     */
    void unlink(long kakaoUserId);

    record TokenInfo(long userId, long appId) {
    }

    /**
     * @param email         카카오계정 대표 이메일. 선택 동의를 하지 않았으면 null
     * @param emailValid    카카오가 준 유효 여부 (is_email_valid)
     * @param emailVerified 카카오가 준 인증 여부 (is_email_verified)
     */
    record KakaoUser(long id, String email, boolean emailValid, boolean emailVerified) {

        /**
         * 저장해도 되는 이메일. 카카오가 유효·인증 둘 다 true 라고 한 주소만 쓴다 —
         * 처리방침 12-22판은 "유효한 이메일만" 받는다고 적었고, 아니면 고지 메일이 엉뚱한 곳으로 간다.
         */
        public Optional<String> usableEmail() {
            if (email == null || email.isBlank() || !emailValid || !emailVerified) {
                return Optional.empty();
            }
            return Optional.of(email);
        }
    }

    /** 카카오 토큰이 없거나 만료됐거나 형식이 틀림 → 401. */
    class InvalidTokenException extends RuntimeException {
        public InvalidTokenException(String message) {
            super(message);
        }
    }

    /** 카카오가 연결 끊기를 4xx 로 거절 — 대개 이미 끊긴 회원이다. */
    class AlreadyUnlinkedException extends RuntimeException {
        public AlreadyUnlinkedException(String message) {
            super(message);
        }
    }

    /** 카카오 서버 장애·시간 초과·설정 누락 → 503. 이용자가 다시 시도하면 될 수 있는 문제다. */
    class UnavailableException extends RuntimeException {
        public UnavailableException(String message) {
            super(message);
        }

        public UnavailableException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
