package com.server.walwang_be.dto;

import com.server.walwang_be.entity.Passport;
import com.server.walwang_be.entity.StampStatus;
import com.server.walwang_be.service.PassportAccessService;

import java.time.Instant;
import java.util.UUID;

/** 내 여권 도장 상세 (GET /user/me/passport/{id}). */
public record PassportDetailResponse(
        UUID id,
        UUID storeId,
        UUID reviewId,
        String stampUrl,
        StampStatus status,
        String photoUrl,
        String storeName,
        Instant createdAt,
        /** 일기. 쓰지 않았으면 null (KAN-45). */
        String diary,
        Instant diaryUpdatedAt,
        long commentCount,
        long likeCount
) {
    public static PassportDetailResponse from(Passport passport, boolean demo, PassportAccessService.Stats stats) {
        return new PassportDetailResponse(
                passport.getPassportId(),
                passport.getStore().getStoreId(),
                passport.getReview().getReviewId(),
                PassportSummaryResponse.stampUrlOf(passport),
                passport.getStatus(),
                passport.getReview().getPhotoUrl(),
                passport.getStore().displayName(demo),
                passport.getCreatedAt(),
                passport.getDiary(),
                passport.getDiaryUpdatedAt(),
                stats.commentCount(),
                stats.likeCount());
    }
}
