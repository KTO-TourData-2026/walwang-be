package com.server.walwang_be.service;

import com.server.walwang_be.dto.RecomputeResultResponse;
import com.server.walwang_be.entity.AccessAction;
import com.server.walwang_be.entity.BlindStatus;
import com.server.walwang_be.entity.DogSize;
import com.server.walwang_be.entity.Review;
import com.server.walwang_be.entity.Store;
import com.server.walwang_be.entity.User;
import com.server.walwang_be.repo.ReviewRepository;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/** KAN-80 의심 리뷰 승인·블라인드. */
class AdminHeldReviewServiceTest {

    private final ReviewRepository reviewRepository = mock(ReviewRepository.class);
    private final AccessLogService accessLogService = mock(AccessLogService.class);
    private final ReviewService reviewService = mock(ReviewService.class);
    private final AdminHeldReviewService service =
            new AdminHeldReviewService(reviewRepository, accessLogService, reviewService);

    private Review heldReview() {
        User user = mock(User.class);
        given(user.getUserId()).willReturn(UUID.randomUUID());
        Store store = mock(Store.class);
        given(store.getStoreId()).willReturn(UUID.randomUUID());
        given(store.displayName(anyBoolean())).willReturn("가게");
        Review review = Review.builder().user(user).store(store)
                .dogAllowed(false).dogSize(DogSize.LARGE).verified(true).build();
        review.hold("STORE_BURST");
        UUID id = UUID.randomUUID();
        given(reviewRepository.findById(id)).willReturn(Optional.of(review));
        given(reviewService.recomputeStore(any(), anyBoolean()))
                .willReturn(new RecomputeResultResponse(UUID.randomUUID(), "가게", 3, List.of()));
        lastId = id;
        return review;
    }

    private UUID lastId;

    @Test
    void 승인하면_정상_노출로_바꾸고_기록하고_다시_센다() {
        Review review = heldReview();

        var applied = service.approve(lastId, "정상 방문 후기", "admin", "1.1.1.1");

        assertThat(review.getBlindStatus()).isEqualTo(BlindStatus.NORMAL);
        assertThat(applied.countedReviews()).isEqualTo(3);
        verify(accessLogService).recordInCurrentTransaction(eq("admin"), eq("1.1.1.1"),
                eq(AccessAction.APPROVE_HELD_REVIEW), any(), any());
        verify(reviewService).recomputeStore(any(), eq(false));
    }

    @Test
    void 블라인드하면_임시조치_상태가_된다() {
        Review review = heldReview();

        service.blind(lastId, "허위 거절 리뷰", "admin", "1.1.1.1");

        assertThat(review.getBlindStatus()).isEqualTo(BlindStatus.BLINDED);
        verify(accessLogService).recordInCurrentTransaction(any(), any(),
                eq(AccessAction.BLIND_REVIEW), any(), any());
    }

    @Test
    void 사유가_없거나_보류가_아니면_아무것도_바꾸지_않는다() {
        Review review = heldReview();
        assertThatThrownBy(() -> service.approve(lastId, " ", "admin", "ip"))
                .isInstanceOf(AdminModerationService.ModerationRejected.class);

        review.approveHold();
        assertThatThrownBy(() -> service.approve(lastId, "사유", "admin", "ip"))
                .isInstanceOf(AdminModerationService.ModerationRejected.class);
        verify(accessLogService, never()).recordInCurrentTransaction(any(), any(), any(), any(), any());
    }
}
