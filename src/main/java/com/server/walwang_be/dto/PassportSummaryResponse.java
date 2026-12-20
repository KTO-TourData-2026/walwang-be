package com.server.walwang_be.dto;

import com.server.walwang_be.client.PawStampClient;
import com.server.walwang_be.entity.Passport;
import com.server.walwang_be.entity.StampStatus;
import com.server.walwang_be.service.PassportAccessService;

import java.time.Instant;
import java.util.UUID;

/** 내 여권 미리보기 한 칸 (GET /user/me/passport). */
public record PassportSummaryResponse(
        UUID id,
        String stampUrl,
        StampStatus status,
        Instant createdAt,
        /** 일기를 썼는지 (KAN-45). */
        boolean hasDiary,
        /** 블라인드되지 않은 댓글 수 (KAN-45). */
        long commentCount,
        long likeCount
) {
    public static PassportSummaryResponse from(Passport passport, PassportAccessService.Stats stats) {
        return new PassportSummaryResponse(
                passport.getPassportId(),
                stampUrlOf(passport),
                passport.getStatus(),
                passport.getCreatedAt(),
                passport.hasDiary(),
                stats.commentCount(),
                stats.likeCount());
    }

    /** 아직 도장이 없으면 기본 발도장. */
    public static String stampUrlOf(Passport passport) {
        return passport.getStampUrl() == null ? PawStampClient.DEFAULT_STAMP_URL : passport.getStampUrl();
    }
}
