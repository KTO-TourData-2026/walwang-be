package com.server.walwang_be.service;

import com.server.walwang_be.client.ReceiptOcrClient;
import com.server.walwang_be.client.SupabaseStorageClient;
import com.server.walwang_be.dto.ReviewCreateRequest;
import com.server.walwang_be.entity.DogSize;
import com.server.walwang_be.entity.Passport;
import com.server.walwang_be.entity.Review;
import com.server.walwang_be.entity.StampStatus;
import com.server.walwang_be.entity.Store;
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
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.endsWith;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * KAN-75 리뷰 등록 흐름: 사진 업로드는 저장 트랜잭션 전에, 도장은 커밋 뒤에.
 * 저장이 실패하면 올린 파일을 지우고 영수증 토큰을 되돌린다.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ReviewCreateFlowTest {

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
    @Mock PlatformTransactionManager transactionManager;

    @InjectMocks ReviewService reviewService;

    private final UUID userId = UUID.randomUUID();
    private final UUID storeId = UUID.randomUUID();
    private final MockMultipartFile photo = new MockMultipartFile("photo", "a.jpg", "image/jpeg", new byte[]{1});
    private ReceiptTokenRepository.Taken taken;

    @BeforeEach
    void setUp() {
        given(rateLimiter.tryAcquire(any(), any(), anyInt(), any())).willReturn(true);
        Store store = mock(Store.class);
        given(store.getStoreId()).willReturn(storeId);
        given(storeRepository.findById(storeId)).willReturn(Optional.of(store));
        given(receiptTokenRepository.find("token"))
                .willReturn(Optional.of(new ReceiptTokenRepository.Issued(userId, storeId)));
        taken = new ReceiptTokenRepository.Taken(userId + ":" + storeId, Duration.ofMinutes(20));
        given(receiptTokenRepository.take("token")).willReturn(Optional.of(taken));
        given(imageProcessor.process(any())).willReturn(new ImageProcessor.ProcessedImage(new byte[]{1}, new byte[]{2}));
        given(storageClient.upload(endsWith("-original.jpg"), any(), any())).willReturn("https://x/original.jpg");
        given(storageClient.upload(endsWith("-thumb.jpg"), any(), any())).willReturn("https://x/thumb.jpg");
        given(storeSizeStatusRepository.findByStore_StoreIdAndDemo(any(), eq(false))).willReturn(List.of());
    }

    private ReviewCreateRequest request() {
        return new ReviewCreateRequest(storeId, "token", true, DogSize.SMALL_MEDIUM, "좋아요", List.of());
    }

    @Test
    void 저장이_실패하면_올린_사진을_지우고_영수증_토큰을_되돌린다() {
        given(reviewRepository.save(any())).willThrow(new IllegalStateException("DB 오류"));

        assertThatThrownBy(() -> reviewService.create(userId, request(), photo, false))
                .isInstanceOf(IllegalStateException.class);

        verify(storageClient).deleteByPublicUrlQuietly("https://x/original.jpg");
        verify(storageClient).deleteByPublicUrlQuietly("https://x/thumb.jpg");
        verify(receiptTokenRepository).restore("token", taken);
        verify(passportService, never()).generateStampNow(any());
    }

    @Test
    void 도장은_저장_트랜잭션이_커밋된_뒤에_만든다() {
        Review review = mock(Review.class);
        UUID reviewId = UUID.randomUUID();
        given(review.getReviewId()).willReturn(reviewId);
        given(reviewRepository.save(any())).willReturn(review);
        Passport passport = mock(Passport.class);
        UUID passportId = UUID.randomUUID();
        given(passport.getPassportId()).willReturn(passportId);
        given(passportService.createFor(any(), any(), any())).willReturn(passport);
        given(passportService.generateStampNow(passportId))
                .willReturn(new StampGenerator.StampResult(StampStatus.READY, "https://x/stamp.png"));

        var response = reviewService.create(userId, request(), photo, false);

        InOrder order = inOrder(storageClient, reviewRepository, transactionManager, passportService);
        order.verify(storageClient).upload(endsWith("-original.jpg"), any(), any());
        order.verify(reviewRepository).save(any());
        order.verify(transactionManager).commit(any());
        order.verify(passportService).generateStampNow(passportId);
        assertThat(response.passportId()).isEqualTo(passportId);
        assertThat(response.stampStatus()).isEqualTo(StampStatus.READY);
        verify(receiptTokenRepository, never()).restore(any(), any());
    }
}
