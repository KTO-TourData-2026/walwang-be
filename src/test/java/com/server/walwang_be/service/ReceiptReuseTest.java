package com.server.walwang_be.service;

import com.server.walwang_be.client.ReceiptOcrClient;
import com.server.walwang_be.client.SupabaseStorageClient;
import com.server.walwang_be.dto.ReceiptVerifyResponse;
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
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/** KAN-52: 지문(4개 값 해시)이나 같은 사진이 이미 쓰였으면 ALREADY_USED, 4개 값이 없으면 지문 검사만 건너뛴다. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ReceiptReuseTest {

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
    @Mock ReceiptFingerprintRepository fingerprintRepository;

    @InjectMocks ReviewService reviewService;

    private final UUID userId = UUID.randomUUID();
    private final UUID storeId = UUID.randomUUID();
    private final MockMultipartFile receipt = new MockMultipartFile("receipt", "r.jpg", "image/jpeg", new byte[]{9, 9});
    private final ReceiptOcrClient.ReceiptFields fields =
            new ReceiptOcrClient.ReceiptFields("123-45-67890", "2026-12-20 13:05", "ab12 34", "12,000원");

    @BeforeEach
    void setUp() {
        given(rateLimiter.tryAcquire(any(), any(), anyInt(), any())).willReturn(true);
        Store store = org.mockito.Mockito.mock(Store.class);
        given(store.getName()).willReturn("멍카페");
        given(storeRepository.findById(storeId)).willReturn(Optional.of(store));
    }

    @Test
    void 같은_지문이_있으면_ALREADY_USED_이고_토큰을_주지_않는다() {
        given(ocrClient.verify(any(), eq(storeId), any())).willReturn(new ReceiptOcrClient.OcrResult("멍카페", 0.95, fields));
        given(fingerprintRepository.existsById(ReceiptFingerprints.of(fields).orElseThrow())).willReturn(true);

        ReceiptVerifyResponse response = reviewService.verifyReceipt(userId, storeId, receipt, false);

        assertThat(response.verified()).isFalse();
        assertThat(response.reason()).isEqualTo("ALREADY_USED");
        assertThat(response.receiptToken()).isNull();
        verify(receiptTokenRepository, never()).save(anyString(), any(), any(), any(), any());
    }

    @Test
    void 처음_쓰는_영수증이면_지문과_사진_해시를_토큰에_싣는다() {
        given(ocrClient.verify(any(), eq(storeId), any())).willReturn(new ReceiptOcrClient.OcrResult("멍카페", 0.95, fields));

        ReceiptVerifyResponse response = reviewService.verifyReceipt(userId, storeId, receipt, false);

        assertThat(response.verified()).isTrue();
        verify(receiptTokenRepository).save(eq(response.receiptToken()), eq(userId), eq(storeId),
                eq(ReceiptFingerprints.of(fields).orElseThrow()), eq(ReceiptFingerprints.imageHash(new byte[]{9, 9})));
    }

    @Test
    void OCR이_4개_값을_안_주면_지문_없이_통과하고_같은_사진만_막는다() {
        given(ocrClient.verify(any(), eq(storeId), any())).willReturn(new ReceiptOcrClient.OcrResult("멍카페", 0.95));

        assertThat(reviewService.verifyReceipt(userId, storeId, receipt, false).verified()).isTrue();
        verify(fingerprintRepository, never()).existsById(any());

        given(fingerprintRepository.existsByImageHash(any())).willReturn(true);
        assertThat(reviewService.verifyReceipt(userId, storeId, receipt, false).reason()).isEqualTo("ALREADY_USED");
    }

    @Test
    void AI가_보낸_지문을_그대로_쓰고_같은_지문이면_막는다() {
        String aiFingerprint = "AB".repeat(32);
        given(ocrClient.verify(any(), eq(storeId), any()))
                .willReturn(new ReceiptOcrClient.OcrResult("멍카페", 0.95, null, aiFingerprint));

        ReceiptVerifyResponse first = reviewService.verifyReceipt(userId, storeId, receipt, false);
        assertThat(first.verified()).isTrue();
        // 대문자로 와도 소문자로 다듬어 저장한다
        verify(receiptTokenRepository).save(eq(first.receiptToken()), eq(userId), eq(storeId),
                eq("ab".repeat(32)), eq(ReceiptFingerprints.imageHash(new byte[]{9, 9})));

        given(fingerprintRepository.existsById("ab".repeat(32))).willReturn(true);
        assertThat(reviewService.verifyReceipt(userId, storeId, receipt, false).reason()).isEqualTo("ALREADY_USED");
    }

    @Test
    void AI_지문이_64자_16진수가_아니면_버리고_사진_해시만_본다() {
        assertThat(ReceiptFingerprints.fromAi("not-a-hash")).isEmpty();
        assertThat(ReceiptFingerprints.fromAi("a".repeat(63))).isEmpty();
        assertThat(ReceiptFingerprints.fromAi(null)).isEmpty();
        assertThat(ReceiptFingerprints.fromAi(" " + "0f".repeat(32) + " ")).contains("0f".repeat(32));
    }

    @Test
    void 지문은_표기가_달라도_같은_영수증이면_같다() {
        var other = new ReceiptOcrClient.ReceiptFields("1234567890", "20261220 1305", "AB1234", "12000");
        assertThat(ReceiptFingerprints.of(other)).isEqualTo(ReceiptFingerprints.of(fields));
        assertThat(ReceiptFingerprints.of(new ReceiptOcrClient.ReceiptFields("1234567890", null, "AB1234", "12000")))
                .isEmpty();
    }
}
