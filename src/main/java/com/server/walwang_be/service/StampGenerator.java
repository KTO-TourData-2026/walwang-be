package com.server.walwang_be.service;

import com.server.walwang_be.client.HttpTimeouts;
import com.server.walwang_be.client.PawStampClient;
import com.server.walwang_be.client.SupabaseStorageClient;
import com.server.walwang_be.entity.Passport;
import com.server.walwang_be.entity.StampStatus;
import com.server.walwang_be.repo.PassportRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

/**
 * 발도장 한 건을 실제로 만드는 자리.
 *
 * PassportService에서 따로 떼어냈다. 같은 빈 안에서 부르면 프록시를 거치지 않아
 * 트랜잭션이 통째로 무시되는 사고가 있었다 — 빈을 나눠 두면 그 사고가 구조적으로 막힌다.
 *
 * 외부 호출(사진 내려받기 → AI 실루엣 → Storage 업로드)은 DB 트랜잭션 밖에서 한다 (KAN-75).
 * 예전에는 트랜잭션 안에서 최대 8초를 기다려, 그동안 DB 커넥션 하나가 묶였다.
 * 지금은 짧은 트랜잭션 두 번(읽기 / 결과 쓰기) 사이에 외부 호출을 둔다.
 * 그래서 이 메서드는 트랜잭션 안에서 부르면 안 된다 — 리뷰 등록은 커밋 뒤에 부른다.
 */
@Slf4j
@Service
public class StampGenerator {

    /** 리뷰 원본 사진(1600px JPEG) 내려받기. Supabase 공개 URL 이다. */
    static final Duration DOWNLOAD_TIMEOUT = Duration.ofSeconds(10);

    private final PassportRepository passportRepository;
    private final PawStampClient pawStampClient;
    private final SupabaseStorageClient storageClient;
    private final TransactionTemplate tx;
    private final RestClient downloadClient = RestClient.builder()
            .requestFactory(HttpTimeouts.factory(DOWNLOAD_TIMEOUT))
            .build();

    public StampGenerator(PassportRepository passportRepository,
                          PawStampClient pawStampClient,
                          SupabaseStorageClient storageClient,
                          PlatformTransactionManager transactionManager) {
        this.passportRepository = passportRepository;
        this.pawStampClient = pawStampClient;
        this.storageClient = storageClient;
        this.tx = new TransactionTemplate(transactionManager);
    }

    /** 1단계에서 읽어 오는 값. 엔티티를 트랜잭션 밖으로 들고 나가지 않는다. */
    private record Target(StampStatus status, String stampUrl, String photoUrl, UUID userId) {
    }

    /**
     * 도장을 만들어 여권에 붙이고, 확정된 상태를 돌려준다.
     *
     * 예외를 밖으로 내보내지 않는다 — 도장 하나 때문에 리뷰 등록 응답이 실패하면 안 된다.
     * 실루엣을 못 딴 것(정상 응답), 물어보지 못한 것(장애·타임아웃), 만든 걸 못 올린 것(스토리지 실패)은
     * 밖에서는 셋 다 FALLBACK이고, 구분은 로그로만 남는다.
     */
    public StampResult generate(UUID passportId) {
        // 1. 읽기 (짧은 트랜잭션)
        Target target = tx.execute(status -> passportRepository.findWithReviewByPassportId(passportId)
                .map(p -> new Target(p.getStatus(), p.getStampUrl(), p.getReview().getPhotoUrl(),
                        p.getUser().getUserId()))
                .orElse(null));
        if (target == null) {
            // 리뷰가 지워졌다. 붙일 자리가 없으니 기본값만 돌려준다.
            return new StampResult(StampStatus.FALLBACK, PawStampClient.DEFAULT_STAMP_URL);
        }
        if (target.status() != StampStatus.PENDING) {
            // 사진이 없어 만들 때 이미 확정됐거나, 재시도가 겹쳐 다른 쪽이 먼저 끝냈다.
            return new StampResult(target.status(), target.stampUrl());
        }

        // 2. 외부 호출 (트랜잭션 밖)
        String uploadedUrl = null;
        String photoUrl = target.photoUrl();
        if (photoUrl != null && !photoUrl.isBlank()) {
            try {
                Optional<byte[]> stamp = pawStampClient.createStamp(download(photoUrl));
                if (stamp.isPresent()) {
                    // userId는 UUID다. %d로 찍으면 IllegalFormatConversionException이 난다.
                    String path = "stamps/%s/%s.png".formatted(target.userId(), UUID.randomUUID());
                    uploadedUrl = storageClient.upload(path, stamp.get(), MediaType.IMAGE_PNG);
                }
                // 비어 있으면 AI가 실루엣을 못 딴 것이다. 장애가 아니라 정상 응답이다.
            } catch (RuntimeException e) {
                // 타임아웃(ai.stamp-timeout), AI 장애, 스토리지 실패가 모두 여기로 온다.
                // 예외 종류만 남긴다 — 메시지에 사진 URL이 섞여 나가는 걸 막는다.
                log.warn("발도장 생성 실패, 기본 발도장으로 확정합니다: passportId={} / {}",
                        passportId, e.getClass().getSimpleName());
            }
        }

        // 3. 결과 쓰기 (짧은 트랜잭션). 그사이 다른 쪽이 먼저 확정했으면 그 값을 따른다.
        String stampUrl = uploadedUrl;
        StampResult result;
        try {
            result = tx.execute(status -> {
                Passport passport = passportRepository.findById(passportId).orElse(null);
                if (passport == null) {
                    return null;
                }
                if (passport.getStatus() == StampStatus.PENDING) {
                    if (stampUrl != null) {
                        passport.applyStamp(stampUrl);
                    } else {
                        passport.applyFallback(PawStampClient.DEFAULT_STAMP_URL);
                    }
                }
                return new StampResult(passport.getStatus(), passport.getStampUrl());
            });
        } catch (RuntimeException e) {
            log.warn("발도장 결과 저장 실패: passportId={} / {}", passportId, e.getClass().getSimpleName());
            result = null;
        }

        boolean ours = result != null && stampUrl != null && stampUrl.equals(result.stampUrl());
        if (stampUrl != null && !ours) {
            // 올린 도장을 쓰지 못했다(리뷰가 지워졌거나 다른 쪽이 먼저 확정). 고아 파일을 남기지 않는다.
            storageClient.deleteByPublicUrlQuietly(stampUrl);
        }
        return result != null ? result : new StampResult(StampStatus.FALLBACK, PawStampClient.DEFAULT_STAMP_URL);
    }

    private byte[] download(String photoUrl) {
        byte[] photo = downloadClient.get()
                .uri(photoUrl)
                .retrieve()
                .body(byte[].class);

        if (photo == null || photo.length == 0) {
            // URL은 남기지 않는다. 리뷰 사진의 위치라 로그로 흘릴 값이 아니다.
            throw new IllegalStateException("사진을 내려받지 못했습니다.");
        }
        return photo;
    }

    /** 확정된 도장. 리뷰 등록 응답이 이 값을 그대로 내보낸다. */
    public record StampResult(StampStatus status, String stampUrl) {
    }
}
