package com.server.walwang_be.dto;

import com.server.walwang_be.entity.Passport;
import com.server.walwang_be.entity.StampStatus;
import com.server.walwang_be.service.PassportAccessService;

import java.time.Instant;
import java.util.UUID;

/** 다른 회원 여권 한 칸 (GET /users/{userId}/passport). liked 는 내가 눌렀는지. */
public record ProfilePassportItemResponse(
        UUID id,
        String stampUrl,
        StampStatus status,
        Instant createdAt,
        boolean hasDiary,
        long commentCount,
        long likeCount,
        boolean liked
) {
    public static ProfilePassportItemResponse from(Passport passport, PassportAccessService.Stats stats) {
        return new ProfilePassportItemResponse(passport.getPassportId(), PassportSummaryResponse.stampUrlOf(passport),
                passport.getStatus(), passport.getCreatedAt(), passport.hasDiary(),
                stats.commentCount(), stats.likeCount(), stats.liked());
    }
}
