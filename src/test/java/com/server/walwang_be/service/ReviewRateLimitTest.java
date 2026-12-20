package com.server.walwang_be.service;

import com.server.walwang_be.client.ReceiptOcrClient;
import com.server.walwang_be.client.SupabaseStorageClient;
import com.server.walwang_be.dto.ReviewCreateRequest;
import com.server.walwang_be.dto.ReviewReportRequest;
import com.server.walwang_be.entity.DogSize;
import com.server.walwang_be.repo.PassportRepository;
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
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verifyNoInteractions;

/** KAN-53: 리뷰 등록 1시간 10건, 영수증 인증 1시간 20회, 신고 1시간 20건. 한도에 걸리면 아무것도 건드리지 않는다. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ReviewRateLimitTest {

    @Mock ReviewRepository reviewRepository;
    @Mock ReviewReportRepository reviewReportRepository;
    @Mock StoreRepository storeRepository;
    @Mock StoreSizeStatusRepository storeSizeStatusRepository;
    @Mock StoreTagCountRepository storeTagCountRepository;
    @Mock UserRepository userRepository;
    @Mock ReceiptTokenRepository receiptTokenRepository;
    @Mock SupabaseStorageClient storageClient;
    @Mock ImageProcessor imageProcessor;
    @Mock ReceiptOcrClient ocrClient;
    @Mock PassportService passportService;
    @Mock PassportRepository passportRepository;
    @Mock EmbeddingService embeddingService;
    @Mock RequestRateLimiter rateLimiter;

    @InjectMocks ReviewService reviewService;
    @InjectMocks ReviewReportService reviewReportService;

    private final UUID userId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        given(rateLimiter.tryAcquire(any(), any(), anyInt(), any())).willReturn(false);
    }

    @Test
    void 리뷰_등록_한도에_걸리면_영수증_토큰을_쓰지_않는다() {
        ReviewCreateRequest request = new ReviewCreateRequest(UUID.randomUUID(), "token", true,
                DogSize.SMALL_MEDIUM, "좋아요", List.of());

        assertThatThrownBy(() -> reviewService.create(userId, request, null, false))
                .isInstanceOf(RateLimitExceededException.class);
        verifyNoInteractions(receiptTokenRepository, reviewRepository);
    }

    @Test
    void 영수증_인증_한도에_걸리면_OCR을_부르지_않는다() {
        assertThatThrownBy(() -> reviewService.verifyReceipt(userId, UUID.randomUUID(), null, false))
                .isInstanceOf(RateLimitExceededException.class);
        verifyNoInteractions(ocrClient, storeRepository);
    }

    @Test
    void 리뷰_신고는_댓글_신고와_같은_통으로_센다() {
        UUID reviewId = UUID.randomUUID();
        com.server.walwang_be.entity.User author = org.mockito.Mockito.mock(com.server.walwang_be.entity.User.class);
        given(author.getUserId()).willReturn(UUID.randomUUID());
        com.server.walwang_be.entity.Review review = org.mockito.Mockito.mock(com.server.walwang_be.entity.Review.class);
        given(review.getUser()).willReturn(author);
        given(reviewRepository.findById(reviewId)).willReturn(java.util.Optional.of(review));

        assertThatThrownBy(() -> reviewReportService.report(userId, reviewId, new ReviewReportRequest("욕설")))
                .isInstanceOf(RateLimitExceededException.class);
        org.mockito.Mockito.verify(rateLimiter).tryAcquire(eq("report"), eq(userId.toString()), eq(20), any());
        org.mockito.Mockito.verify(reviewReportRepository, org.mockito.Mockito.never()).save(any());
    }
}
