package com.server.walwang_be.service;

import com.server.walwang_be.client.PawStampClient;
import com.server.walwang_be.client.ReceiptOcrClient;
import com.server.walwang_be.client.SupabaseStorageClient;
import com.server.walwang_be.dto.RecomputeResultResponse;
import com.server.walwang_be.dto.ReceiptVerifyResponse;
import com.server.walwang_be.dto.ReviewCreateRequest;
import com.server.walwang_be.dto.ReviewCreateResponse;
import com.server.walwang_be.dto.SizeStatusResponse;
import com.server.walwang_be.dto.StoreStatusSummary;
import com.server.walwang_be.entity.AvailabilityStatus;
import com.server.walwang_be.entity.BlindStatus;
import com.server.walwang_be.entity.DogSize;
import com.server.walwang_be.entity.Passport;
import com.server.walwang_be.entity.ReceiptFingerprint;
import com.server.walwang_be.entity.Review;
import com.server.walwang_be.entity.Store;
import com.server.walwang_be.entity.StoreSizeStatus;
import com.server.walwang_be.entity.StoreTag;
import com.server.walwang_be.entity.StoreTagCount;
import com.server.walwang_be.entity.User;
import com.server.walwang_be.repo.PassportRepository;
import com.server.walwang_be.repo.RequestRateLimiter;
import com.server.walwang_be.repo.ReceiptFingerprintRepository;
import com.server.walwang_be.repo.ReceiptTokenRepository;
import com.server.walwang_be.repo.ReviewReportRepository;
import com.server.walwang_be.repo.ReviewRepository;
import com.server.walwang_be.repo.StoreRepository;
import com.server.walwang_be.repo.StoreSizeStatusRepository;
import com.server.walwang_be.repo.StoreTagCountRepository;
import com.server.walwang_be.repo.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class ReviewService {

    /**
     * 리뷰 점수가 절반으로 줄어드는 데 걸리는 기간.
     * 1년 전 "출입 가능"이 어제 것과 같은 무게를 가지면 안 되기 때문에 둔다.
     */
    private static final double HALF_LIFE_DAYS = 90.0;

    /**
     * 리뷰 한 건의 최소 무게.
     *
     * 하한이 없으면 오래된 리뷰의 무게가 0으로 수렴해, 리뷰가 아무리 많아도
     * 가게가 결국 UNKNOWN으로 떨어진다. 옛 정보라도 아주 없는 것보다는 낫다.
     *
     * 하한에 닿는 시점은 HALF_LIFE_DAYS * log2(1/MIN_WEIGHT), 약 156일이다.
     * 그 뒤로는 모든 리뷰가 같은 무게라 점수 비율이 건수 비율로 수렴하고 더 움직이지 않는다 —
     * 저장된 점수가 시간이 지나 낡는 폭도 여기서 멈춘다.
     */
    private static final double MIN_WEIGHT = 0.3;

    private static final long MAX_RECEIPT_BYTES = 10L * 1024 * 1024;
    private static final Set<String> ALLOWED_IMAGE_TYPES =
            Set.of(MediaType.IMAGE_JPEG_VALUE, MediaType.IMAGE_PNG_VALUE);

    /** 신규기능 정리 8장: 영수증 인증 1시간 20회, 리뷰 등록 1시간 10건 (사용자당). */
    static final int RECEIPT_VERIFY_LIMIT = 20;
    static final int REVIEW_CREATE_LIMIT = 10;

    private final ReviewRepository reviewRepository;
    private final ReviewReportRepository reviewReportRepository;
    private final StoreRepository storeRepository;
    private final StoreSizeStatusRepository storeSizeStatusRepository;
    private final StoreTagCountRepository storeTagCountRepository;
    private final UserRepository userRepository;
    private final ReceiptTokenRepository receiptTokenRepository;
    private final SupabaseStorageClient storageClient;
    private final ImageProcessor imageProcessor;
    private final ReceiptOcrClient ocrClient;
    private final PassportService passportService;
    private final PassportRepository passportRepository;
    private final EmbeddingService embeddingService;
    private final RequestRateLimiter rateLimiter;
    private final PlatformTransactionManager transactionManager;
    private final ReceiptFingerprintRepository receiptFingerprintRepository;

    /**
     * 영수증 인증. 상호명이 맞으면 30분짜리 토큰을 내주고,
     * 리뷰 등록은 그 토큰이 있어야만 통과한다 — 가보지 않은 가게에 리뷰를 쓰지 못하게 하는 장치다.
     */
    /**
     * @param demo 대조는 언제나 실제 상호로 한다 — 영수증에 찍힌 건 실명이라
     *             가명으로 맞춰보면 무엇도 통과하지 못한다. 가명은 응답에만 쓴다.
     */
    // 트랜잭션을 걸지 않는다 (KAN-75). OCR 은 최대 20초라 그동안 DB 커넥션을 쥐고 있으면 풀이 바닥난다.
    // 가게 조회는 레포지토리 호출 한 번이라 그 자리에서 짧게 끝난다.
    public ReceiptVerifyResponse verifyReceipt(UUID userId, UUID storeId,
                                               MultipartFile receipt, boolean demo) {
        // OCR 한 번이 AI 서버 비용이라 가게 조회보다 먼저 센다 (KAN-53, 신규기능 정리 8장).
        if (!rateLimiter.tryAcquire("receipt-verify", userId.toString(), RECEIPT_VERIFY_LIMIT, Duration.ofHours(1))) {
            throw new RateLimitExceededException("영수증 인증 요청이 너무 많습니다. 잠시 후 다시 시도해 주세요.");
        }
        Store store = storeRepository.findById(storeId)
                .orElseThrow(() -> new NoSuchElementException("존재하지 않는 가게입니다."));
        validateReceiptFile(receipt);

        // 읽기 실패(422)와 OCR 장애(503)는 클라이언트가 다르게 대응해야 하므로
        // 여기서 잡지 않고 예외 그대로 올려보낸다.
        ReceiptOcrClient.OcrResult ocr = ocrClient.verify(receipt, storeId, store.getName());
        // OCR이 읽어온 건 영수증의 실제 상호다. 시연 중에는 그대로 내보내지 않는다.
        String matchedName = demo ? store.displayName(true) : ocr.matchedName();

        // 통과 기준은 AI가 준 verified가 아니라 우리가 정한다 —
        // 임계값을 조정할 때 AI 서비스를 다시 배포하지 않아도 되게 하려는 것이다.
        double similarity = ocr.similarity();

        if (similarity < StoreNameMatcher.THRESHOLD) {
            return ReceiptVerifyResponse.mismatch(matchedName, similarity);
        }

        // 같은 영수증 재사용 차단 (KAN-52). 지문(4개 값의 해시)이나 같은 사진이 이미 리뷰에 쓰였으면 막는다.
        // 지문은 AI 가 만들어 보낸다. 4개 중 하나라도 못 읽어 지문이 없으면 사진 해시만 본다.
        // (예전 규약대로 4개 값이 오면 서버가 직접 만든다 — 지금 AI 는 보내지 않는다.)
        String fingerprint = ReceiptFingerprints.fromAi(ocr.fingerprint())
                .or(() -> ReceiptFingerprints.of(ocr.fields()))
                .orElse(null);
        String imageHash = imageHash(receipt);
        if ((fingerprint != null && receiptFingerprintRepository.existsById(fingerprint))
                || (imageHash != null && receiptFingerprintRepository.existsByImageHash(imageHash))) {
            return ReceiptVerifyResponse.alreadyUsed(matchedName, similarity);
        }

        String token = UUID.randomUUID().toString();
        receiptTokenRepository.save(token, userId, storeId, fingerprint, imageHash);
        return ReceiptVerifyResponse.verified(matchedName, similarity, token);
    }

    /**
     * 리뷰 등록.
     *
     * @param demo 시연 모드. OCR 인증을 건너뛰는 대신 그 리뷰는 실제 데이터에 섞이지 않는다 —
     *             verified=false로 남아 남에게 보이지 않고, 집계·임베딩도 건드리지 않는다.
     *             도장은 정상적으로 찍힌다(여권도 is_demo=true로 생긴다).
     */
    /*
     * 트랜잭션을 메서드 전체에 걸지 않는다 (KAN-75). 사진 처리·Storage 업로드·도장(AI 최대 8초)이
     * 트랜잭션 안에 있으면 그동안 DB 커넥션이 묶여 풀이 바닥난다. 세 단계로 나눈다.
     *   1. 준비(트랜잭션 밖): 요청 제한, 영수증 토큰, 가게 확인, 사진 처리·업로드
     *   2. 저장(짧은 트랜잭션): 리뷰·여권 저장, 점수 재집계
     *   3. 도장(트랜잭션 밖): 커밋 뒤에 만들고 응답에 확정값을 싣는다
     * 2가 실패하면 1에서 올린 파일을 지우고 영수증 토큰을 되돌린다.
     */
    public ReviewCreateResponse create(UUID userId, ReviewCreateRequest request,
                                       MultipartFile photo, boolean demo) {
        // 한도는 영수증 토큰을 쓰기 전에 본다 — 429 로 끊긴 요청이 토큰을 태우면 안 된다 (KAN-53).
        if (!rateLimiter.tryAcquire("review-create", userId.toString(), REVIEW_CREATE_LIMIT, Duration.ofHours(1))) {
            throw new RateLimitExceededException("리뷰를 너무 많이 쓰고 있습니다. 잠시 후 다시 시도해 주세요.");
        }
        // 같은 가게 하루 1회 (KAN-55). 영수증 토큰을 쓰거나 사진을 올리기 전에 먼저 끊는다 —
        // 저장 단계에서 한 번 더 본다(동시에 두 요청이 온 경우).
        requireFirstReviewToday(userId, request.storeId());

        // 시연 모드는 영수증을 받지 않는다. 가보지 않은 가게에도 쓸 수 있다는 뜻이라
        // 아래에서 verified=false로 남겨 실제 데이터와 갈라 둔다.
        // 거절당한 방문도 영수증을 요구하지 않는다 — 결제를 못 했으니 낼 영수증이 없다.
        // 토큰을 들고 왔다면 재사용을 막으려고 그대로 소비한다.
        ConsumedToken consumed = ConsumedToken.NONE;
        if (!demo && (request.dogAllowed() || hasReceiptToken(request))) {
            consumed = consumeReceiptToken(userId, request);
        }
        ReceiptTokenRepository.Issued receipt = consumed.issued();

        List<String> uploaded = new ArrayList<>();
        Store store;
        SavedReview saved;
        try {
            // ── 1. 준비 ──
            store = storeRepository.findById(request.storeId())
                    .orElseThrow(() -> new NoSuchElementException("존재하지 않는 가게입니다."));
            Set<StoreTag> tags = toTags(request.tags());

            // 사진은 선택이다. 거절당한 리뷰는 남길 사진이 없다.
            String photoUrl = null;
            String thumbnailUrl = null;
            if (photo != null && !photo.isEmpty()) {
                validateImageFile(photo);
                ImageProcessor.ProcessedImage processed = imageProcessor.process(photo);
                // storeId는 UUID다. %d로 찍으면 IllegalFormatConversionException이 난다.
                String base = "reviews/%s/%s".formatted(store.getStoreId(), UUID.randomUUID());
                photoUrl = storageClient.upload(base + "-original.jpg", processed.original(), MediaType.IMAGE_JPEG);
                uploaded.add(photoUrl);
                thumbnailUrl = storageClient.upload(base + "-thumb.jpg", processed.thumbnail(), MediaType.IMAGE_JPEG);
                uploaded.add(thumbnailUrl);
            }

            // ── 2. 저장 ──
            UUID storeId = store.getStoreId();
            String savedPhotoUrl = photoUrl;
            String savedThumbnailUrl = thumbnailUrl;
            saved = new TransactionTemplate(transactionManager).execute(status ->
                    saveReview(userId, storeId, request, tags, savedPhotoUrl, savedThumbnailUrl, demo, receipt));
        } catch (RuntimeException e) {
            // Storage 와 Redis 는 DB 와 함께 롤백되지 않는다. 고아 파일을 지우고, 실패했는데
            // 영수증을 다시 찍게 만들지 않도록 토큰을 되돌린다 (KAN-92).
            deleteFiles(uploaded);
            consumed.restore().run();
            throw e;
        }

        // ── 3. 도장 ──
        // 프론트가 캐싱 때문에 등록 응답에서 최종 stampUrl을 받아야 해서 여기서 기다린다.
        // ai.stamp-timeout(기본 8초)에서 끊기고, 못 받으면 FALLBACK으로 확정된다.
        // 예외는 올라오지 않는다 — AI가 죽어도 리뷰 등록은 성공해야 한다. 리뷰는 이미 커밋됐다.
        StampGenerator.StampResult stamp = saved.passportId() == null
                ? null
                : passportService.generateStampNow(saved.passportId());

        return new ReviewCreateResponse(
                saved.reviewId(),
                saved.passportId(),
                // 확정된 최종 주소가 그대로 나간다. 도장을 찍지 않은 리뷰(동반 불가)는
                // 화면이 비지 않도록 기본 발도장 자리만 채워 보낸다.
                stamp == null ? PawStampClient.DEFAULT_STAMP_URL : stamp.stampUrl(),
                stamp == null ? null : stamp.status(),
                // 방금 쓴 리뷰가 속한 축의 상태를 돌려준다. 다른 축을 보여주면
                // 화면이 방금 한 일과 무관한 등급을 그린다.
                summarize(store, demo));
    }

    /** create 2단계. TransactionTemplate 안에서만 부른다. */
    private SavedReview saveReview(UUID userId, UUID storeId, ReviewCreateRequest request, Set<StoreTag> tags,
                                   String photoUrl, String thumbnailUrl, boolean demo,
                                   ReceiptTokenRepository.Issued receipt) {
        // 1단계에서 읽은 가게는 트랜잭션 밖 객체라 다시 읽는다. 재집계·여권이 이 트랜잭션의 가게를 써야 한다.
        Store store = storeRepository.findById(storeId)
                .orElseThrow(() -> new NoSuchElementException("존재하지 않는 가게입니다."));
        requireFirstReviewToday(userId, storeId);
        User user = userRepository.getReferenceById(userId);
        Review review = Review.builder()
                .user(user)
                .store(store)
                .dogAllowed(request.dogAllowed())
                .dogSize(request.dogSize())
                .photoUrl(photoUrl)
                .thumbnailUrl(thumbnailUrl)
                .content(request.content())
                .tags(tags)
                .demo(demo)
                // 시연 리뷰만 인증에서 뺀다. 영수증 없이 쓴 거절 리뷰는 인증으로 친다 —
                // 거절을 증명할 수단이 구조적으로 없고, 빼면 "불가" 정보가 영영 쌓이지 않는다.
                // 허위 거절 리뷰는 신고와 재가입 차단으로 대응한다.
                .verified(!demo)
                .build();

        // 의심 리뷰 보류 (KAN-78·79). 집계에 들어가는 실제 거절 리뷰만 본다 — 시연 리뷰는 원래 집계 밖이다.
        // 보류된 리뷰는 아래 재집계에서 저절로 빠진다(재집계는 NORMAL 만 센다).
        if (!demo && !request.dogAllowed()) {
            List<ReviewHoldRules.Reason> reasons = holdReasons(userId, storeId, request.dogSize());
            if (!reasons.isEmpty()) {
                review.hold(ReviewHoldRules.encode(reasons));
                log.info("리뷰 보류: storeId={} reasons={}", storeId, ReviewHoldRules.encode(reasons));
            }
        }
        review = reviewRepository.save(review);

        reviewRepository.flush();

        // 영수증 지문은 리뷰를 등록하는 이 순간에 저장한다 (KAN-52). 같은 영수증으로 동시에 두 리뷰가 오면
        // fingerprint PK 가 한쪽을 막는다(409) — 그쪽은 저장이 통째로 롤백된다.
        if (receipt != null && receipt.fingerprint() != null) {
            receiptFingerprintRepository.saveAndFlush(ReceiptFingerprint.builder()
                    .fingerprint(receipt.fingerprint())
                    .imageHash(receipt.imageHash())
                    .store(store)
                    .review(review)
                    .build());
        }

        // 시연 리뷰는 어느 축의 점수도 움직이지 않는다 — 인증되지 않은 리뷰라
        // 시연 쪽 집계에서도 빠진다. 시연 쪽 행은 목 리뷰로만 채워진다.
        if (review.isVerified()) {
            recompute(store, demo);
        }

        // 도장은 동반 가능했던 방문에만 찍는다 — 거절당한 기록은 여권에 남기지 않는다.
        // 시연 리뷰에도 그대로 찍는다. 여권은 리뷰의 is_demo를 물려받아 시연 쪽에만 남는다.
        Passport passport = request.dogAllowed()
                ? passportService.createFor(user, store, review)
                : null;

        // 리뷰가 하나 붙으면 그 가게의 설명이 달라진다. AI가 벡터를 다시 계산하도록
        // 알려만 둔다 — 실패해도 리뷰 등록은 그대로 성공이다.
        // 시연 리뷰는 부르지 않는다. 임베딩은 실제 리뷰로 만든 것이라
        // 시연 중에 쓴 문장이 섞이면 그 표현으로 가게가 검색된다.
        if (review.isVerified()) {
            afterCommit(() -> embeddingService.refreshAsync(storeId));
        }
        return new SavedReview(review.getReviewId(), passport == null ? null : passport.getPassportId());
    }

    private record SavedReview(UUID reviewId, UUID passportId) {
    }

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    /**
     * 같은 가게 하루 1회 (KAN-55). "하루"는 한국 시간 0시 기준이다.
     * 남아 있는 리뷰만 센다 — 오늘 쓴 리뷰를 지웠으면 다시 쓸 수 있다. 블라인드·보류된 것도 센다.
     */
    private void requireFirstReviewToday(UUID userId, UUID storeId) {
        Instant startOfToday = LocalDate.now(KST).atStartOfDay(KST).toInstant();
        if (reviewRepository.existsByUser_UserIdAndStore_StoreIdAndCreatedAtGreaterThanEqual(
                userId, storeId, startOfToday)) {
            throw new IllegalStateException("같은 가게에는 하루에 한 번만 리뷰를 쓸 수 있습니다.");
        }
    }

    /** 이번 거절 리뷰가 걸리는 의심 규칙. 저장 전에 부르므로 센 값에 이번 리뷰는 들어 있지 않다. */
    private List<ReviewHoldRules.Reason> holdReasons(UUID userId, UUID storeId, DogSize dogSize) {
        Instant now = Instant.now();
        return ReviewHoldRules.evaluate(
                flipsToImpossible(storeId, dogSize, now),
                reviewRepository.countRecentRejectionsAtStore(storeId, userId, now.minus(ReviewHoldRules.STORE_WINDOW)),
                reviewRepository.countRecentRejectionsByUser(userId, storeId, now.minus(ReviewHoldRules.USER_WINDOW)));
    }

    /**
     * 이번 거절 리뷰가 들어가면 이 크기의 판정이 IMPOSSIBLE 로 바뀌는지.
     * 재집계(recompute)와 같은 리뷰·같은 가중치로 지금 판정과 넣은 뒤 판정을 계산해 견준다.
     * 저장된 store_size_status 는 낡았을 수 있어 쓰지 않는다.
     */
    private boolean flipsToImpossible(UUID storeId, DogSize dogSize, Instant now) {
        double possibleScore = 0;
        double impossibleScore = 0;
        int possibleCount = 0;
        int impossibleCount = 0;
        for (Review review : reviewRepository.findByStore_StoreIdAndDemoAndVerifiedTrueAndBlindStatus(
                storeId, false, BlindStatus.NORMAL)) {
            if (review.getDogSize() != dogSize) {
                continue;
            }
            double weight = weight(review.getCreatedAt(), now);
            if (review.isDogAllowed()) {
                possibleScore += weight;
                possibleCount++;
            } else {
                impossibleScore += weight;
                impossibleCount++;
            }
        }
        AvailabilityStatus before = AvailabilityStatus.of(possibleScore, impossibleScore, possibleCount, impossibleCount);
        AvailabilityStatus after = AvailabilityStatus.of(
                possibleScore, impossibleScore + weight(now, now), possibleCount, impossibleCount + 1);
        return before != AvailabilityStatus.IMPOSSIBLE && after == AvailabilityStatus.IMPOSSIBLE;
    }

    /** 내 리뷰 삭제. 남의 리뷰는 존재를 알려주지 않고 403으로 끊는다. */
    @Transactional
    public void delete(UUID userId, UUID reviewId) {
        Review review = reviewRepository.findById(reviewId)
                .orElseThrow(() -> new NoSuchElementException("존재하지 않는 리뷰입니다."));

        if (!review.getUser().getUserId().equals(userId)) {
            throw new AccessDeniedException("자신이 쓴 리뷰만 삭제할 수 있습니다.");
        }
        Store store = review.getStore();
        // 엔티티가 사라진 뒤에는 못 읽으므로 URL과 인증 여부를 미리 빼둔다.
        String photoUrl = review.getPhotoUrl();
        String thumbnailUrl = review.getThumbnailUrl();
        // 도장 파일도 같은 이유로 먼저 챙긴다. 여권 행이 지워지면 주소를 잃는다.
        List<String> stampUrls = passportRepository.findStoredStampUrlsByReview(reviewId);
        boolean counted = review.isVerified();
        // 지운 리뷰가 속한 축을 다시 센다. 반대쪽 축은 이 리뷰를 세지 않았으므로 그대로 둔다.
        boolean countedOnDemoAxis = review.isDemo();

        // 여권과 신고가 리뷰를 참조하므로 먼저 지운다.
        // 다녀온 증거가 사라지면 도장도 남지 않고, 사라진 리뷰를 향한 신고도 의미가 없다.
        passportRepository.deleteByReview_ReviewId(reviewId);
        reviewReportRepository.deleteByReview_ReviewId(reviewId);
        reviewRepository.delete(review);
        // 재집계가 삭제된 리뷰를 다시 세지 않도록 먼저 DB에 반영한다.
        reviewRepository.flush();

        // 애초에 세지도, 임베딩에 넣지도 않은 리뷰라면 빠져도 달라지는 게 없다.
        // 등록 때 부르지 않았으니 삭제 때도 부르지 않는다.
        if (counted) {
            recompute(store, countedOnDemoAxis);
            // 리뷰가 빠져도 가게 설명이 달라진다. 등록 때와 같은 이유로 갱신을 알린다.
            afterCommit(() -> embeddingService.refreshAsync(store.getStoreId()));
        }
        List<String> files = new ArrayList<>(stampUrls);
        files.add(photoUrl);
        files.add(thumbnailUrl);
        deleteFilesAfterCommit(files);
    }

    /**
     * 파일 삭제는 커밋이 끝난 뒤에 한다.
     *
     * 트랜잭션 안에서 지워버리면, 이후 커밋이 실패해 롤백됐을 때
     * 리뷰는 살아있는데 사진만 사라진 상태가 된다 — 화면에 깨진 이미지가 남는다.
     * 반대로 커밋 후 삭제가 실패하면 고아 파일이 남을 뿐이라 화면은 멀쩡하다.
     */
    private void deleteFilesAfterCommit(List<String> publicUrls) {
        afterCommit(() -> deleteFiles(publicUrls));
    }

    /** 롤백되면 되돌릴 수 없는 일(파일 삭제, 외부 호출)은 커밋 확정 후에 한다. */
    private void afterCommit(Runnable action) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            action.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                action.run();
            }
        });
    }

    /** 빈 자리는 넘긴다 — 사진 없는 리뷰나 폴백 도장이라 지울 파일이 없는 경우다. */
    private void deleteFiles(List<String> publicUrls) {
        for (String publicUrl : publicUrls) {
            storageClient.deleteByPublicUrlQuietly(publicUrl);
        }
    }

    private boolean hasReceiptToken(ReviewCreateRequest request) {
        return request.receiptToken() != null && !request.receiptToken().isBlank();
    }

    /** 꺼낸 영수증 토큰. restore 는 리뷰 저장이 실패했을 때 토큰을 되돌린다. */
    private record ConsumedToken(ReceiptTokenRepository.Issued issued, Runnable restore) {
        static final ConsumedToken NONE = new ConsumedToken(null, () -> { });
    }

    /** 영수증 이미지 해시. 읽지 못하면 null — 사진 해시 검사만 건너뛴다. */
    private static String imageHash(MultipartFile receipt) {
        try {
            return ReceiptFingerprints.imageHash(receipt.getBytes());
        } catch (java.io.IOException e) {
            return null;
        }
    }

    private ConsumedToken consumeReceiptToken(UUID userId, ReviewCreateRequest request) {
        // DTO에서 @NotBlank를 뺐으므로(시연 모드·거절 리뷰가 토큰 없이 온다) 여기서 막는다.
        // 400을 그대로 유지하려고 IllegalArgumentException을 쓴다.
        if (!hasReceiptToken(request)) {
            throw new IllegalArgumentException("영수증 인증이 필요합니다.");
        }
        ReceiptTokenRepository.Issued issued = receiptTokenRepository.find(request.receiptToken())
                .orElseThrow(() -> new AccessDeniedException("영수증 인증이 만료되었습니다. 다시 인증해 주세요."));

        // 토큰이 새어 나가도 남의 계정이나 다른 가게에는 쓸 수 없어야 한다.
        if (!issued.userId().equals(userId) || !issued.storeId().equals(request.storeId())) {
            throw new AccessDeniedException("영수증 인증 정보가 요청과 일치하지 않습니다.");
        }
        // 영수증 한 장에 리뷰 하나. 꺼내면서 지워 동시에 온 두 번째 요청은 못 쓰게 하고,
        // 리뷰 등록이 롤백되면 되돌린다 — 실패했는데 영수증을 다시 찍게 만들지 않는다 (KAN-92).
        String token = request.receiptToken();
        ReceiptTokenRepository.Taken taken = receiptTokenRepository.take(token)
                .orElseThrow(() -> new AccessDeniedException("이미 사용한 영수증 인증입니다. 다시 인증해 주세요."));
        return new ConsumedToken(issued, () -> receiptTokenRepository.restore(token, taken));
    }

    /**
     * 없는 code는 여기까지 오지 않는다 — Jackson이 역직렬화 단계에서 걸러
     * HttpMessageNotReadableException(400)으로 끝난다.
     */
    private Set<StoreTag> toTags(List<StoreTag> tags) {
        return (tags == null || tags.isEmpty())
                ? EnumSet.noneOf(StoreTag.class)
                : EnumSet.copyOf(tags);
    }

    /**
     * 가게 하나를 다시 집계하고 결과를 돌려준다.
     *
     * 관리자가 리뷰를 가린 뒤 부르는 자리다. blind_status를 DB에서 직접 바꾸면
     * 등록·삭제 어느 쪽도 아니라 recompute가 저절로 돌지 않는다 —
     * 그대로 두면 목록에서는 사라진 리뷰가 점수에는 남는다.
     *
     * 임베딩 갱신도 여기서 같이 알린다 — 가려진 리뷰의 문장이 임베딩에 남아 있으면
     * 화면에서 지운 표현으로 그 가게가 검색된다. demo=true는 부르지 않는다.
     * 목 데이터는 AI팀이 DB에 직접 넣으면서 임베딩까지 함께 채운다.
     */
    @Transactional
    public RecomputeResultResponse recomputeStore(UUID storeId, boolean demo) {
        Store store = storeRepository.findById(storeId)
                .orElseThrow(() -> new NoSuchElementException("존재하지 않는 가게입니다."));

        recompute(store, demo);
        // 갱신된 값을 그대로 읽어 보여주려면 먼저 반영돼야 한다.
        storeSizeStatusRepository.flush();

        int counted = reviewRepository
                .findByStore_StoreIdAndDemoAndVerifiedTrueAndBlindStatus(
                        storeId, demo, BlindStatus.NORMAL)
                .size();

        List<RecomputeResultResponse.SizeResult> sizes =
                storeSizeStatusRepository.findByStore_StoreIdAndDemo(storeId, demo).stream()
                        .sorted(Comparator.comparing(StoreSizeStatus::getSize))
                        .map(RecomputeResultResponse.SizeResult::from)
                        .toList();

        if (!demo) {
            afterCommit(() -> embeddingService.refreshAsync(storeId));
        }
        // 관리자용 응답이라도 가명 정책 밖에 두지 않는다 — demo가 정한 이름으로 나간다.
        return new RecomputeResultResponse(storeId, store.displayName(demo), counted, sizes);
    }

    /**
     * 가게의 리뷰를 전부 다시 세어 점수·건수·태그를 갈아끼운다.
     *
     * 등록·삭제 양쪽에서 같은 함수를 부르는 게 핵심이다.
     * 더하고 빼는 방식이면 시간가중 점수가 원래대로 돌아오지 않아 오차가 쌓인다.
     *
     * 리뷰가 하나도 없으면 있는 행을 0(마지막 확인 시각은 null)으로 되돌린다. 행은 지우지도 새로 만들지도 않는다 —
     * 행이 없으면 화면이 크기별 상태를 빈 배열로 받아 아무것도 그리지 못한다(seed-store-size-status.sql).
     * 일괄 재집계가 리뷰가 모두 사라진 가게의 옛 점수를 지우는 방법이 이것이다.
     *
     * 축 없는 오버로드는 두지 않는다 — 어느 쪽을 갱신하는지는 부르는 쪽이
     * 언제나 알고 있고, 기본값을 두면 잘못된 축을 조용히 덮어쓰게 된다.
     *
     * @param demo true면 시연용 목 리뷰(is_demo=true)로 집계해 시연 쪽 행에 쓴다
     */
    public void recompute(Store store, boolean demo) {
        // demo가 정한 쪽 리뷰만 센다. 가려진 리뷰는 어느 쪽이든 뺀다 —
        // 화면에서 감췄는데 점수에 남아 있으면 가린 의미가 없다.
        // 인증을 거치지 않은 리뷰도 같은 이유로 뺀다 — 영수증 없이 쓸 수 있는 리뷰가
        // 점수를 움직이면 인증을 둔 의미가 없다.
        List<Review> reviews = reviewRepository.findByStore_StoreIdAndDemoAndVerifiedTrueAndBlindStatus(
                store.getStoreId(), demo, BlindStatus.NORMAL);
        Instant now = Instant.now();

        for (StoreSizeStatus status : sizeStatusRows(store.getStoreId(), demo)) {
            double possibleScore = 0;
            double impossibleScore = 0;
            int possibleCount = 0;
            int impossibleCount = 0;
            Instant lastVerified = null;

            for (Review review : reviews) {
                if (review.getDogSize() != status.getSize()) {
                    continue;
                }
                double weight = weight(review.getCreatedAt(), now);
                if (review.isDogAllowed()) {
                    possibleScore += weight;
                    possibleCount++;
                } else {
                    impossibleScore += weight;
                    impossibleCount++;
                }
                if (lastVerified == null || review.getCreatedAt().isAfter(lastVerified)) {
                    lastVerified = review.getCreatedAt();
                }
            }

            status.applyRecomputed(possibleScore, impossibleScore,
                    possibleCount, impossibleCount, lastVerified);
        }

        recomputeTags(store, reviews, demo);
    }

    private void recomputeTags(Store store, List<Review> reviews, boolean demo) {
        Map<StoreTag, Integer> counts = new EnumMap<>(StoreTag.class);
        for (Review review : reviews) {
            for (StoreTag tag : review.getTags()) {
                counts.merge(tag, 1, Integer::sum);
            }
        }

        Map<StoreTag, StoreTagCount> existing = new EnumMap<>(StoreTag.class);
        storeTagCountRepository.findByStore_StoreIdAndDemoOrderByCountDesc(store.getStoreId(), demo)
                .forEach(row -> existing.put(row.getTag(), row));

        counts.forEach((tag, count) -> {
            StoreTagCount row = existing.remove(tag);
            if (row == null) {
                row = storeTagCountRepository.save(StoreTagCount.builder()
                        .store(store)
                        .tag(tag)
                        .demo(demo)
                        .build());
            }
            row.applyRecomputed(count);
        });

        // 마지막 리뷰가 지워져 아무도 고르지 않게 된 태그는 0으로 되돌린다.
        existing.values().forEach(row -> row.applyRecomputed(0));
    }

    /**
     * 오래된 리뷰일수록 가볍게 센다. HALF_LIFE_DAYS마다 무게가 절반이 되고,
     * MIN_WEIGHT 아래로는 내려가지 않는다.
     */
    private double weight(Instant createdAt, Instant now) {
        double days = (double) Duration.between(createdAt, now).toSeconds()
                / Duration.ofDays(1).toSeconds();
        return Math.max(MIN_WEIGHT, Math.pow(0.5, days / HALF_LIFE_DAYS));
    }

    /**
     * 가게의 크기별 행. 없는 크기는 0 으로 만들고 다시 읽는다 (KAN-83).
     * 새로 적재한 가게는 행이 없어, 예전에는 첫 리뷰가 들어와도 재집계가 고칠 행이 없어 계속 UNKNOWN 이었다.
     */
    private List<StoreSizeStatus> sizeStatusRows(UUID storeId, boolean demo) {
        List<StoreSizeStatus> rows = storeSizeStatusRepository.findByStore_StoreIdAndDemo(storeId, demo);
        if (rows.size() >= DogSize.values().length) {
            return rows;
        }
        java.util.Set<DogSize> present = rows.stream().map(StoreSizeStatus::getSize)
                .collect(java.util.stream.Collectors.toCollection(() -> EnumSet.noneOf(DogSize.class)));
        for (DogSize size : DogSize.values()) {
            if (!present.contains(size)) {
                storeSizeStatusRepository.insertIfAbsent(storeId, size.name(), demo);
            }
        }
        return storeSizeStatusRepository.findByStore_StoreIdAndDemo(storeId, demo);
    }

    private StoreStatusSummary summarize(Store store, boolean demo) {
        // 시연 리뷰처럼 재집계를 타지 않아 행이 없는 축도 있다. 빈 배열 대신 UNKNOWN 으로 채운다 (KAN-83).
        List<SizeStatusResponse> sizeStatus = SizeStatusResponse.fill(
                storeSizeStatusRepository.findByStore_StoreIdAndDemo(store.getStoreId(), demo), null);
        return new StoreStatusSummary(store.getStoreId(), sizeStatus);
    }

    private void validateReceiptFile(MultipartFile receipt) {
        if (receipt == null || receipt.isEmpty()) {
            throw new IllegalArgumentException("영수증 이미지가 필요합니다.");
        }
        if (receipt.getSize() > MAX_RECEIPT_BYTES) {
            throw new IllegalArgumentException("영수증 이미지는 10MB 이하여야 합니다.");
        }
        validateImageFile(receipt);
    }

    private void validateImageFile(MultipartFile file) {
        if (!ALLOWED_IMAGE_TYPES.contains(file.getContentType())) {
            throw new IllegalArgumentException("JPEG 또는 PNG 이미지만 올릴 수 있습니다.");
        }
    }
}
