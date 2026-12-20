package com.server.walwang_be.controller;

import com.server.walwang_be.dto.ProfilePassportDetailResponse;
import com.server.walwang_be.dto.ProfilePassportItemResponse;
import com.server.walwang_be.dto.ProfileReviewItemResponse;
import com.server.walwang_be.dto.SliceResponse;
import com.server.walwang_be.dto.UserProfileViewResponse;
import com.server.walwang_be.service.UserProfileQueryService;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** 작성자 프로필 (KAN-42). 전부 로그인 필요. 차단 관계·없는 회원 404, 여권이 공개 범위 밖이면 403. */
@RestController
@RequiredArgsConstructor
@Validated
public class UserProfileController {

    private final UserProfileQueryService profileService;

    @GetMapping("/users/{userId}")
    public ResponseEntity<UserProfileViewResponse> getProfile(@AuthenticationPrincipal UUID me,
                                                              @PathVariable UUID userId) {
        return ResponseEntity.ok(profileService.getProfile(me, userId));
    }

    /** 공개 범위와 상관없이 항상 보인다. */
    @GetMapping("/users/{userId}/reviews")
    public ResponseEntity<SliceResponse<ProfileReviewItemResponse>> getReviews(
            @AuthenticationPrincipal UUID me,
            @PathVariable UUID userId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(50) int size) {
        return ResponseEntity.ok(profileService.getReviews(me, userId, page, size));
    }

    @GetMapping("/users/{userId}/passport")
    public ResponseEntity<SliceResponse<ProfilePassportItemResponse>> getPassports(
            @AuthenticationPrincipal UUID me,
            @PathVariable UUID userId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(50) int size) {
        return ResponseEntity.ok(profileService.getPassports(me, userId, page, size));
    }

    @GetMapping("/users/{userId}/passport/{passportId}")
    public ResponseEntity<ProfilePassportDetailResponse> getPassport(@AuthenticationPrincipal UUID me,
                                                                     @PathVariable UUID userId,
                                                                     @PathVariable UUID passportId) {
        return ResponseEntity.ok(profileService.getPassport(me, userId, passportId));
    }
}
