package com.server.walwang_be.dto;

import com.server.walwang_be.entity.DogSize;
import com.server.walwang_be.entity.Review;
import com.server.walwang_be.entity.StoreTag;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** 작성자 프로필의 리뷰 한 줄 (GET /users/{userId}/reviews). 가게 이름은 실제 상호다. */
public record ProfileReviewItemResponse(
        UUID reviewId,
        UUID storeId,
        String storeName,
        String type,
        boolean dogAllowed,
        DogSize dogSize,
        String thumbnailUrl,
        String content,
        List<String> tags,
        Instant createdAt
) {
    public static ProfileReviewItemResponse from(Review review) {
        return new ProfileReviewItemResponse(
                review.getReviewId(),
                review.getStore().getStoreId(),
                review.getStore().displayName(false),
                review.getStore().getType(),
                review.isDogAllowed(),
                review.getDogSize(),
                review.getThumbnailUrl(),
                review.getContent(),
                review.getTags().stream().map(StoreTag::label).toList(),
                review.getCreatedAt());
    }
}
