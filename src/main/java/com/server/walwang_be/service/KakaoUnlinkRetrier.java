package com.server.walwang_be.service;

import com.server.walwang_be.client.KakaoClient;
import com.server.walwang_be.config.KakaoProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

/**
 * 탈퇴한 카카오 회원의 카카오 연결 끊기 (KAN-40, 처리방침 5조).
 *
 * 탈퇴 DB 커밋이 끝난 뒤에만 부른다 — 카카오 호출은 되돌릴 수 없어서, DB 가 롤백되면 카카오만 끊긴 회원이 생긴다.
 * 응답을 붙잡지 않도록 kakaoExecutor 에서 돌리고, 카카오 장애면 세 번까지 다시 시도한다.
 * "이미 끊김"은 성공으로 본다. 끝내 실패하면 오류 로그만 남긴다 — 우리 쪽 데이터는 이미 다 지워졌고,
 * 카카오에 남은 연결은 이용자가 카카오 계정 설정에서 끊을 수 있다.
 *
 * 카카오 회원번호는 개인정보라 로그에 남기지 않는다.
 */
@Slf4j
@Component
public class KakaoUnlinkRetrier {

    /** 첫 시도는 바로, 그다음 1초·5초 뒤. */
    static final List<Duration> BACKOFF = List.of(Duration.ZERO, Duration.ofSeconds(1), Duration.ofSeconds(5));

    private final KakaoClient kakaoClient;
    private final KakaoProperties kakaoProperties;
    private final Executor kakaoExecutor;

    public KakaoUnlinkRetrier(KakaoClient kakaoClient,
                              KakaoProperties kakaoProperties,
                              @Qualifier("kakaoExecutor") Executor kakaoExecutor) {
        this.kakaoClient = kakaoClient;
        this.kakaoProperties = kakaoProperties;
        this.kakaoExecutor = kakaoExecutor;
    }

    /** 뒤에서 끊는다. 대기열이 차 있으면 이 자리에서 한 번만 시도한다. */
    public void unlinkLater(long kakaoUserId) {
        try {
            kakaoExecutor.execute(() -> unlinkWithRetry(kakaoUserId));
        } catch (RejectedExecutionException e) {
            log.warn("카카오 연결 끊기 대기열이 가득 차 바로 한 번 시도합니다.");
            tryOnce(kakaoUserId);
        }
    }

    void unlinkWithRetry(long kakaoUserId) {
        if (!kakaoProperties.adminConfigured()) {
            log.error("kakao.admin-key 가 설정되지 않아 탈퇴 회원의 카카오 연결을 끊지 못했습니다.");
            return;
        }
        for (Duration wait : BACKOFF) {
            if (!sleep(wait)) {
                return;
            }
            if (tryOnce(kakaoUserId)) {
                return;
            }
        }
        log.error("탈퇴 회원의 카카오 연결 끊기가 {}번 모두 실패했습니다.", BACKOFF.size());
    }

    /** 끝났으면(끊었거나 이미 끊김) true, 다시 해볼 만하면 false. */
    private boolean tryOnce(long kakaoUserId) {
        try {
            kakaoClient.unlink(kakaoUserId);
            return true;
        } catch (KakaoClient.AlreadyUnlinkedException e) {
            return true;
        } catch (RuntimeException e) {
            log.warn("카카오 연결 끊기 실패 cause={}", e.getClass().getSimpleName());
            return false;
        }
    }

    /** 테스트에서 기다리지 않게 덮어쓴다. 인터럽트되면 false. */
    boolean sleep(Duration wait) {
        if (wait.isZero()) {
            return true;
        }
        try {
            Thread.sleep(wait.toMillis());
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
