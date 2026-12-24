package com.server.walwang_be.service;

import com.server.walwang_be.dto.RecomputeResultResponse;
import com.server.walwang_be.entity.AccessAction;
import com.server.walwang_be.entity.BlindStatus;
import com.server.walwang_be.entity.Review;
import com.server.walwang_be.entity.Store;
import com.server.walwang_be.repo.ReviewRepository;
import com.server.walwang_be.service.AdminModerationService.ModerationRejected;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.NoSuchElementException;
import java.util.UUID;

/**
 * 의심 리뷰(보류) 검토 (KAN-80).
 *
 * <p>보류는 등록 때 규칙(ReviewHoldRules)이 걸고, 풀어주는 것은 사람이다. 승인하면 다른 사람에게 보이고
 * 집계에 들어가며, 블라인드하면 신고 리뷰의 임시조치와 같은 상태(BLINDED)가 된다 — 이후 해제는 신고 화면과 같다.
 *
 * <p>처리는 신고 리뷰와 같은 규칙을 따른다(AdminModerationService 주석): 접속기록과 상태 변경과 재집계를
 * 한 트랜잭션에 담는다.
 */
@Service
@RequiredArgsConstructor
public class AdminHeldReviewService {

    static final int PAGE_SIZE = 20;

    private static final String APPROVE_DETAIL = "리뷰 %s 보류 승인 — 사유: %s";
    private static final String BLIND_DETAIL = "리뷰 %s 보류 중 블라인드(약관 11조) — 사유: %s";

    private final ReviewRepository reviewRepository;
    private final AccessLogService accessLogService;
    private final ReviewService reviewService;

    /** 목록 한 줄. 본문과 사진은 상세에서만 보여준다. */
    public record ListItem(UUID reviewId, String storeName, String nickname, String createdAt,
                           String dogSize, String reasons) {
    }

    public record Detail(UUID reviewId, UUID authorUserId, String nickname, String storeName,
                         String createdAt, String content, boolean hasPhoto, String photoUrl,
                         String dogSize, String reasons) {
    }

    @Transactional(readOnly = true)
    public Page<ListItem> list(int page) {
        return reviewRepository.findByBlindStatusOrderByCreatedAtAsc(BlindStatus.HELD, PageRequest.of(page, PAGE_SIZE))
                .map(review -> new ListItem(
                        review.getReviewId(),
                        review.getStore().displayName(review.isDemo()),
                        review.getUser().getNickname(),
                        AdminViewFormats.dateTime(review.getCreatedAt()),
                        review.getDogSize().label(),
                        ReviewHoldRules.describe(review.getHoldReason())));
    }

    @Transactional(readOnly = true)
    public Detail get(UUID reviewId) {
        Review review = held(reviewId);
        String photo = review.getPhotoUrl() == null ? "" : review.getPhotoUrl();
        return new Detail(
                review.getReviewId(),
                review.getUser().getUserId(),
                review.getUser().getNickname(),
                review.getStore().displayName(review.isDemo()),
                AdminViewFormats.dateTime(review.getCreatedAt()),
                review.getContent() == null ? "" : review.getContent(),
                !photo.isBlank(),
                photo,
                review.getDogSize().label(),
                ReviewHoldRules.describe(review.getHoldReason()));
    }

    /** 승인. 다른 사람에게 보이고 집계에 들어간다. */
    @Transactional
    public AdminModerationService.Applied approve(UUID reviewId, String reason, String operator, String ip) {
        return apply(reviewId, reason, operator, ip, true);
    }

    /** 블라인드. 작성자에게도 보이지 않게 되고 집계에서는 계속 빠진다. */
    @Transactional
    public AdminModerationService.Applied blind(UUID reviewId, String reason, String operator, String ip) {
        return apply(reviewId, reason, operator, ip, false);
    }

    private AdminModerationService.Applied apply(UUID reviewId, String reason, String operator, String ip,
                                                 boolean approve) {
        String trimmed = reason == null ? "" : reason.strip();
        if (trimmed.isEmpty()) {
            throw new ModerationRejected("처리 사유를 입력하세요. 아무것도 바꾸지 않았습니다.");
        }
        if (trimmed.length() > AdminModerationService.REASON_MAX) {
            throw new ModerationRejected("처리 사유는 " + AdminModerationService.REASON_MAX
                    + "자 이내로 입력하세요. 아무것도 바꾸지 않았습니다.");
        }

        Review review = reviewRepository.findById(reviewId)
                .orElseThrow(() -> new NoSuchElementException("리뷰를 찾을 수 없습니다."));
        if (review.getBlindStatus() != BlindStatus.HELD) {
            throw new ModerationRejected("보류 중인 리뷰만 처리할 수 있습니다. 아무것도 바꾸지 않았습니다.");
        }

        accessLogService.recordInCurrentTransaction(
                operator, ip,
                approve ? AccessAction.APPROVE_HELD_REVIEW : AccessAction.BLIND_REVIEW,
                review.getUser().getUserId(),
                (approve ? APPROVE_DETAIL : BLIND_DETAIL).formatted(reviewId, trimmed));

        if (approve) {
            review.approveHold();
        } else {
            review.blind();
        }

        // 승인하면 집계에 들어가므로 다시 센다. 블라인드는 보류 때와 마찬가지로 집계 밖이라 값이 그대로지만,
        // 완료 메시지에 같은 숫자를 보여주려고 함께 부른다.
        Store store = review.getStore();
        boolean demo = review.isDemo();
        RecomputeResultResponse recomputed = reviewService.recomputeStore(store.getStoreId(), demo);
        return new AdminModerationService.Applied(reviewId, store.displayName(demo), recomputed.countedReviews());
    }

    private Review held(UUID reviewId) {
        Review review = reviewRepository.findById(reviewId)
                .orElseThrow(() -> new NoSuchElementException("리뷰를 찾을 수 없습니다."));
        if (review.getBlindStatus() != BlindStatus.HELD) {
            throw new NoSuchElementException("보류 중인 리뷰가 아닙니다.");
        }
        return review;
    }
}
