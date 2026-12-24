package com.server.walwang_be.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * GET /friends 의 한 줄.
 * stampCount 는 공개 범위와 상관없이 준다(약관 제9조 5항 — 리뷰 수·도장 수는 항상 공개).
 */
public record FriendItemResponse(UUID userId, String nickname, String profileImageUrl, int stampCount,
                                 Instant friendsSince) {
}
