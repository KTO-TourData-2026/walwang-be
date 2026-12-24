package com.server.walwang_be.dto;

import com.server.walwang_be.entity.Passport;
import com.server.walwang_be.entity.StampStatus;
import com.server.walwang_be.service.PassportAccessService;

import java.time.Instant;
import java.util.UUID;

/** 다른 회원 도장 상세 (GET /users/{userId}/passport/{passportId}). 도장을 볼 수 있으면 일기도 보인다. */
public record ProfilePassportDetailResponse(
        UUID id,
        UUID storeId,
        String storeName,
        String stampUrl,
        StampStatus status,
        String photoUrl,
        String diary,
        Instant createdAt,
        long commentCount,
        long likeCount,
        boolean liked
) {
    public static ProfilePassportDetailResponse from(Passport passport, PassportAccessService.Stats stats) {
        return new ProfilePassportDetailResponse(passport.getPassportId(), passport.getStore().getStoreId(),
                passport.getStore().displayName(false), PassportSummaryResponse.stampUrlOf(passport),
                passport.getStatus(), passport.getReview().getPhotoUrl(), passport.getDiary(),
                passport.getCreatedAt(), stats.commentCount(), stats.likeCount(), stats.liked());
    }
}
