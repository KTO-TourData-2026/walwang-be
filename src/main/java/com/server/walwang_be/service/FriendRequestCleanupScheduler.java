package com.server.walwang_be.service;

import com.server.walwang_be.repo.FriendRequestRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;

/**
 * 거절·취소된 친구 요청을 처리일로부터 30일 뒤 지운다 (처리방침 4조). 매일 04:45(KST).
 * 접속기록 정리(04:30)와 시각을 비켜 둔다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class FriendRequestCleanupScheduler {

    static final Duration RETENTION = Duration.ofDays(30);

    private final FriendRequestRepository friendRequestRepository;

    @Scheduled(cron = "0 45 4 * * *", zone = "Asia/Seoul")
    @Transactional
    public void purgeResolved() {
        int removed = friendRequestRepository.deleteResolvedBefore(Instant.now().minus(RETENTION));
        if (removed > 0) {
            log.info("처리 후 30일이 지난 친구 요청 {}건을 정리했습니다.", removed);
        }
    }
}
