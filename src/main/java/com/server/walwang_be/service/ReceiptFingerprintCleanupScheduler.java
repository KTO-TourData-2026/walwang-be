package com.server.walwang_be.service;

import com.server.walwang_be.repo.ReceiptFingerprintRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;

/**
 * 영수증 지문·이미지 해시를 후기 등록일로부터 1년 뒤 지운다 (처리방침 4조, KAN-52). 매일 05:00(KST).
 * 지문은 리뷰 등록 순간에 만들어지므로 created_at 이 곧 후기 등록일이다.
 * 후기가 지워졌거나 탈퇴한 회원의 지문(review_id = null)도 같은 기준으로 남은 기간만 보관한다(5조⑥).
 * 접속기록(04:30)·친구 요청(04:45) 정리와 시각을 비켜 둔다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ReceiptFingerprintCleanupScheduler {

    static final Duration RETENTION = Duration.ofDays(365);

    private final ReceiptFingerprintRepository fingerprintRepository;

    @Scheduled(cron = "0 0 5 * * *", zone = "Asia/Seoul")
    @Transactional
    public void purgeExpired() {
        int removed = fingerprintRepository.deleteCreatedBefore(Instant.now().minus(RETENTION));
        if (removed > 0) {
            log.info("보유 기간(1년)이 지난 영수증 지문 {}건을 정리했습니다.", removed);
        }
    }
}
