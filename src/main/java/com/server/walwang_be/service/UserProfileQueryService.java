package com.server.walwang_be.service;

import com.server.walwang_be.dto.ProfilePassportDetailResponse;
import com.server.walwang_be.dto.ProfilePassportItemResponse;
import com.server.walwang_be.dto.ProfileReviewItemResponse;
import com.server.walwang_be.dto.SliceResponse;
import com.server.walwang_be.dto.UserProfileViewResponse;
import com.server.walwang_be.entity.Passport;
import com.server.walwang_be.entity.User;
import com.server.walwang_be.repo.PassportRepository;
import com.server.walwang_be.repo.ReviewRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Slice;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.NoSuchElementException;
import java.util.UUID;

/**
 * 작성자 프로필 (KAN-42). 가게 리뷰·댓글에서 작성자를 누르면 오는 화면.
 *
 * 항상 보이는 것: 닉네임, 프로필 사진, 리뷰 목록, 리뷰 수, 도장 수 (약관 제9조 5항)
 * 공개 범위 안에서만: 여권(도장 이미지·도장을 만든 사진·일기) — 밖이면 403
 * 차단 관계(양방향)·없는 회원: 404
 */
@Service
@RequiredArgsConstructor
public class UserProfileQueryService {

    private final PassportAccessService access;
    private final FriendService friendService;
    private final ReviewRepository reviewRepository;
    private final PassportRepository passportRepository;

    /** GET /users/{userId} */
    @Transactional(readOnly = true)
    public UserProfileViewResponse getProfile(UUID viewerId, UUID userId) {
        User user = access.requireVisibleUser(viewerId, userId);
        FriendService.RelationView relation = friendService.relationOf(viewerId, userId);
        return new UserProfileViewResponse(
                user.getUserId(),
                user.getNickname(),
                user.getProfileImageUrl(),
                relation.relation(),
                access.canViewPassport(viewerId, user),
                reviewRepository.countPublicByUser(userId, viewerId),
                passportRepository.countByUser_UserId(userId),
                relation.friendRequestId());
    }

    /** GET /users/{userId}/reviews — 공개 범위와 상관없이 항상. */
    @Transactional(readOnly = true)
    public SliceResponse<ProfileReviewItemResponse> getReviews(UUID viewerId, UUID userId, int page, int size) {
        access.requireVisibleUser(viewerId, userId);
        return SliceResponse.of(reviewRepository.findPublicByUser(userId, viewerId, PageRequest.of(page, size)),
                ProfileReviewItemResponse::from);
    }

    /** GET /users/{userId}/passport — 공개 범위 밖이면 403. */
    @Transactional(readOnly = true)
    public SliceResponse<ProfilePassportItemResponse> getPassports(UUID viewerId, UUID userId, int page, int size) {
        User owner = access.requireVisibleUser(viewerId, userId);
        if (!access.canViewPassport(viewerId, owner)) {
            throw new AccessDeniedException("공개 범위 밖의 여권입니다.");
        }
        Slice<Passport> slice = passportRepository.findSliceByUser(userId, PageRequest.of(page, size));
        var stats = access.statsOf(viewerId, slice.getContent().stream().map(Passport::getPassportId).toList());
        return SliceResponse.of(slice, p -> ProfilePassportItemResponse.from(p,
                stats.getOrDefault(p.getPassportId(), PassportAccessService.Stats.EMPTY)));
    }

    /** GET /users/{userId}/passport/{passportId} — 다른 회원의 도장이면 404, 공개 범위 밖 403. */
    @Transactional(readOnly = true)
    public ProfilePassportDetailResponse getPassport(UUID viewerId, UUID userId, UUID passportId) {
        Passport passport = access.requireViewablePassport(viewerId, passportId);
        if (!passport.getUser().getUserId().equals(userId)) {
            throw new NoSuchElementException("존재하지 않는 도장입니다.");
        }
        return ProfilePassportDetailResponse.from(passport, access.statsOf(viewerId, passportId));
    }
}
