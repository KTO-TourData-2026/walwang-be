package com.server.walwang_be.security;

import java.util.List;
import java.util.Locale;

/**
 * 관리자 역할 (KAN-97). 신고만 처리하는 사람이 회원 정보까지 보지 않게 나눈다.
 *
 * MODERATOR: 리뷰·댓글 신고 조회와 블라인드·해제
 * ADMIN:     MODERATOR 의 전부 + 회원 조회·해지, 점수 재집계, 접속기록 열람
 */
public enum AdminRole {
    MODERATOR,
    ADMIN;

    public static final String ROLE_MODERATOR = "ROLE_MODERATOR";
    public static final String ROLE_ADMIN = "ROLE_ADMIN";

    /** 비어 있으면 ADMIN(AdminProperties.Account 참고), 모르는 값이면 null. */
    static AdminRole parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return ADMIN;
        }
        try {
            return valueOf(raw.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** ADMIN 은 MODERATOR 권한도 함께 갖는다. */
    public List<String> authorities() {
        return this == ADMIN ? List.of(ROLE_MODERATOR, ROLE_ADMIN) : List.of(ROLE_MODERATOR);
    }
}
