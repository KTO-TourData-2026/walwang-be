package com.server.walwang_be.dto;

import java.time.Instant;
import java.util.UUID;

/** GET /user/me/blocks 의 한 줄. */
public record BlockItemResponse(UUID userId, String nickname, Instant blockedAt) {
}
