package com.server.walwang_be.service;

import com.server.walwang_be.client.ReceiptOcrClient;
import com.server.walwang_be.client.SupabaseStorageClient;
import com.server.walwang_be.dto.ReviewCreateRequest;
import com.server.walwang_be.entity.BlindStatus;
import com.server.walwang_be.entity.DogSize;
import com.server.walwang_be.entity.Review;
import com.server.walwang_be.entity.Store;
import com.server.walwang_be.repo.PassportRepository;
import com.server.walwang_be.repo.ReceiptFingerprintRepository;
import com.server.walwang_be.repo.ReceiptTokenRepository;
import com.server.walwang_be.repo.RequestRateLimiter;
import com.server.walwang_be.repo.ReviewReportRepository;
import com.server.walwang_be.repo.ReviewRepository;
import com.server.walwang_be.repo.StoreRepository;
import com.server.walwang_be.repo.StoreSizeStatusRepository;
import com.server.walwang_be.repo.StoreTagCountRepository;
import com.server.walwang_be.repo.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * KAN-55 같은 가게 하루 1회, KAN-78·79 의심 거절 리뷰 보류.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ReviewHoldTest {

    @Mock ReviewRepository reviewRepository;
    @Mock ReviewReportRepository reviewReportRepository;
    @Mock StoreRepository storeRepository;
    @Mock StoreSizeStatusRepository storeSizeStatusRepository;
    @Mock StoreTagCountRepository storeTagCountRepository;
    @Mock UserRepository userRepository;
    @Mock ReceiptTokenRepository receiptTokenRepository;
    @Mock ReceiptFingerprintRepository receiptFingerprintRepository;
    @Mock SupabaseStorageClient storageClient;
    @Mock ImageProcessor imageProcessor;
    @Mock ReceiptOcrClient ocrClient;
    @Mock PassportService passportService;
    @Mock PassportRepository passportRepository;
    @Mock EmbeddingService embeddingService;
    @Mock RequestRateLimiter rateLimiter;
    @Mock PlatformTransactionManager transactionManager;

    @InjectMocks ReviewService reviewService;

    private final UUID userId = UUID.randomUUID();
    private final UUID storeId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        given(rateLimiter.tryAcquire(any(), any(), anyInt(), any())).willReturn(true);
        Store store = mock(Store.class);
        given(store.getStoreId()).willReturn(storeId);
        given(storeRepository.findById(storeId)).willReturn(Optional.of(store));
        given(reviewRepository.save(any())).willAnswer(invocation -> invocation.getArgument(0));
        given(storeSizeStatusRepository.findByStore_StoreIdAndDemo(any(), eq(false))).willReturn(List.of());
    }

    private ReviewCreateRequest rejection() {
        return new ReviewCreateRequest(storeId, null, false, DogSize.LARGE, "입장 거절당했어요", List.of());
    }

    private Review saved() {
        ArgumentCaptor<Review> captor = ArgumentCaptor.forClass(Review.class);
        verify(reviewRepository).save(captor.capture());
        return captor.getValue();
    }

    // ── 하루 1회 ──────────────────────────────────────────────

    @Test
    void 오늘_이미_쓴_가게면_409로_막고_영수증_토큰은_건드리지_않는다() {
        given(reviewRepository.existsByUser_UserIdAndStore_StoreIdAndCreatedAtGreaterThanEqual(
                eq(userId), eq(storeId), any())).willReturn(true);
        ReviewCreateRequest request = new ReviewCreateRequest(
                storeId, "token", true, DogSize.SMALL_MEDIUM, "좋아요", List.of());

        assertThatThrownBy(() -> reviewService.create(userId, request, null, false))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("하루에 한 번");
        verify(receiptTokenRepository, never()).take(any());
        verify(reviewRepository, never()).save(any());
    }

    @Test
    void 하루의_시작은_한국_시간_0시다() {
        reviewService.create(userId, rejection(), null, false);

        ArgumentCaptor<Instant> since = ArgumentCaptor.forClass(Instant.class);
        verify(reviewRepository, org.mockito.Mockito.atLeastOnce())
                .existsByUser_UserIdAndStore_StoreIdAndCreatedAtGreaterThanEqual(eq(userId), eq(storeId), since.capture());
        Instant expected = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Seoul"))
                .atStartOfDay(java.time.ZoneId.of("Asia/Seoul")).toInstant();
        assertThat(since.getValue()).isEqualTo(expected);
    }

    // ── 의심 리뷰 보류 ─────────────────────────────────────────

    @Test
    void 규칙에_걸리지_않는_거절_리뷰는_그대로_노출된다() {
        reviewService.create(userId, rejection(), null, false);

        assertThat(saved().getBlindStatus()).isEqualTo(BlindStatus.NORMAL);
    }

    /** 이 가게의 LARGE 거절 리뷰 두 건이 이미 정상 노출 중이라, 이번 것이 3건째가 되면 판정이 불가로 바뀐다. */
    private void twoRejectionsAlreadyCounted() {
        // 목을 먼저 만든다 — given(...) 안에서 다른 목을 스텁하면 Mockito 가 스텁을 끝내지 못한다.
        List<Review> counted = List.of(rejectionReview(), rejectionReview());
        given(reviewRepository.findByStore_StoreIdAndDemoAndVerifiedTrueAndBlindStatus(storeId, false, BlindStatus.NORMAL))
                .willReturn(counted);
    }

    private Review rejectionReview() {
        Review review = mock(Review.class);
        given(review.getDogSize()).willReturn(DogSize.LARGE);
        given(review.isDogAllowed()).willReturn(false);
        given(review.getCreatedAt()).willReturn(Instant.now());
        return review;
    }

    @Test
    void 판정을_불가로_바꾸는_거절이_3시간_안에_3건째면_보류한다() {
        twoRejectionsAlreadyCounted();
        given(reviewRepository.countRecentRejectionsAtStore(eq(storeId), eq(userId), any())).willReturn(2L);

        reviewService.create(userId, rejection(), null, false);

        Review review = saved();
        assertThat(review.getBlindStatus()).isEqualTo(BlindStatus.HELD);
        assertThat(review.getHoldReason()).isEqualTo("STORE_BURST");
        // 몰림은 3시간 구간으로 센다.
        ArgumentCaptor<Instant> since = ArgumentCaptor.forClass(Instant.class);
        verify(reviewRepository).countRecentRejectionsAtStore(eq(storeId), eq(userId), since.capture());
        assertThat(since.getValue()).isBetween(Instant.now().minusSeconds(3 * 3600 + 60), Instant.now().minusSeconds(3 * 3600 - 60));
    }

    @Test
    void 판정을_바꾸지_않으면_몰려도_보류하지_않는다() {
        // 이미 집계된 거절이 없으니 이번 것이 들어가도 1건이라 판정이 안 바뀐다.
        given(reviewRepository.countRecentRejectionsAtStore(eq(storeId), eq(userId), any())).willReturn(5L);

        reviewService.create(userId, rejection(), null, false);

        assertThat(saved().getBlindStatus()).isEqualTo(BlindStatus.NORMAL);
    }

    @Test
    void 판정이_바뀌어도_천천히_쌓인_거절이면_보류하지_않는다() {
        twoRejectionsAlreadyCounted();
        given(reviewRepository.countRecentRejectionsAtStore(eq(storeId), eq(userId), any())).willReturn(0L);

        reviewService.create(userId, rejection(), null, false);

        assertThat(saved().getBlindStatus()).isEqualTo(BlindStatus.NORMAL);
    }

    @Test
    void 한_계정이_24시간_안에_3곳째_거절_리뷰면_보류한다() {
        given(reviewRepository.countRecentRejectionsByUser(eq(userId), eq(storeId), any())).willReturn(2L);

        reviewService.create(userId, rejection(), null, false);

        assertThat(saved().getHoldReason()).isEqualTo("USER_BURST");
    }

    @Test
    void 시연_리뷰는_규칙을_보지_않는다() {
        given(reviewRepository.countRecentRejectionsAtStore(any(), any(), any())).willReturn(5L);

        reviewService.create(userId, rejection(), null, true);

        assertThat(saved().getBlindStatus()).isEqualTo(BlindStatus.NORMAL);
    }

    // ── 규칙 자체 ─────────────────────────────────────────────

    @Test
    void 규칙은_두_가지를_함께_본다() {
        assertThat(ReviewHoldRules.evaluate(true, 1, 1)).isEmpty();
        assertThat(ReviewHoldRules.evaluate(false, 9, 0)).isEmpty();
        assertThat(ReviewHoldRules.evaluate(true, 2, 2))
                .containsExactly(ReviewHoldRules.Reason.STORE_BURST, ReviewHoldRules.Reason.USER_BURST);
        // 뺀 규칙 이름이 예전 데이터에 남아 있어도 화면이 깨지지 않는다.
        assertThat(ReviewHoldRules.describe("STORE_BURST,NEW_ACCOUNT"))
                .isEqualTo("3시간 안에 거절 리뷰 3건째로 판정이 불가로 바뀜 / NEW_ACCOUNT");
    }

    @Test
    void 보류는_정상_리뷰에만_걸고_승인하면_정상으로_돌아간다() {
        Review review = Review.builder().dogAllowed(false).dogSize(DogSize.LARGE).verified(true).build();

        review.hold("USER_BURST");
        assertThatThrownBy(() -> review.hold("USER_BURST")).isInstanceOf(IllegalStateException.class);
        review.approveHold();

        assertThat(review.getBlindStatus()).isEqualTo(BlindStatus.NORMAL);
        assertThat(review.getHoldReason()).isEqualTo("USER_BURST");
        assertThatThrownBy(review::approveHold).isInstanceOf(IllegalStateException.class);
    }
}
