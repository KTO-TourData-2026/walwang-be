package com.server.walwang_be.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

/**
 * 오래 걸리는 작업을 요청 스레드 밖으로 뺀다.
 *
 * 큐 길이를 무제한으로 두지 않는 이유는, 외부 서비스가 느려질 때 작업이 끝없이 쌓이면
 * 메모리만 먹다가 서버가 통째로 죽기 때문이다.
 *
 * 발도장 풀은 없앴다 — 도장 생성이 리뷰 등록 트랜잭션 안에서 동기로 끝나
 * 요청 스레드 밖으로 나갈 일이 없어졌다.
 */
@Slf4j
@Configuration
@EnableAsync
@EnableScheduling
public class AsyncConfig {

    /**
     * 티맵 구간 조회용.
     *
     * 코스 하나에 구간이 2~4개인데 순차로 부르면 그만큼 시간이 쌓인다.
     * 구간끼리는 서로를 필요로 하지 않아 동시에 불러도 된다.
     *
     * 임베딩과 풀을 나눈다 — 한쪽이 밀린다고 다른 쪽이 굶으면 안 된다.
     */
    @Bean("tmapExecutor")
    public Executor tmapExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(4);
        executor.setMaxPoolSize(8);
        executor.setQueueCapacity(50);
        executor.setThreadNamePrefix("tmap-");
        executor.initialize();
        return executor;
    }

    /**
     * 비밀번호 재설정 메일(KAN-37). 응답을 먼저 돌려주고 메일은 여기서 보낸다 —
     * 가입된 주소일 때만 Resend 를 부르므로, 요청 스레드에서 보내면 응답이 느린 것으로 가입 여부가 드러난다.
     *
     * 큐가 넘치면 거절한다(기본 AbortPolicy). 조용히 버리지 않는다 — 버리면 코드와 쿨다운만 남고
     * 메일은 안 나가는데 아무도 모른다. 거절은 PasswordResetService 가 받아 코드·쿨다운을 거두고 경고를 남긴다.
     */
    @Bean("mailExecutor")
    public Executor mailExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(2);
        executor.setQueueCapacity(50);
        executor.setThreadNamePrefix("mail-");
        executor.initialize();
        return executor;
    }

    /**
     * 카카오 연결 끊기 웹훅 처리(KAN-35). 카카오는 3초 안에 200을 받아야 하고, 실패가 쌓이면 웹훅을 끈다.
     * 그래서 응답을 먼저 돌려주고 탈퇴·연동 삭제는 여기서 한다 — 탈퇴는 사진 파일 삭제까지 있어 오래 걸릴 수 있다.
     *
     * 큐가 넘치면 거절한다(기본 AbortPolicy). 받는 쪽이 경고를 남긴다.
     */
    @Bean("kakaoExecutor")
    public Executor kakaoExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(2);
        executor.setQueueCapacity(100);
        executor.setThreadNamePrefix("kakao-");
        executor.initialize();
        return executor;
    }

    /**
     * 임베딩 갱신용.
     *
     * 티맵 풀과 나눈다 — 코스 조회가 구간을 한꺼번에 밀어 넣는 사이에
     * 짧게 끝날 갱신 호출까지 같이 밀리면 안 된다.
     */
    @Bean("embeddingExecutor")
    public Executor embeddingExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(100);
        executor.setThreadNamePrefix("embedding-");
        // 큐가 넘치면 0.5초 동안 한 번 더 넣어 보고, 그래도 안 되면 경고를 남기고 버린다 (KAN-93).
        // 조용히 버리면 가게 설명이 낡은 채로 남는데 아무도 모른다. 다음 리뷰가 들어오면 다시 갱신된다.
        // 기다리는 쪽은 커밋을 마친 요청 스레드라 길게 붙잡지 않는다.
        executor.setRejectedExecutionHandler((task, rejected) -> {
            try {
                if (rejected.getQueue().offer(task, 500, TimeUnit.MILLISECONDS)) {
                    return;
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            log.warn("임베딩 갱신 대기열이 가득 차 이번 갱신을 건너뜁니다 (대기 {}건)", rejected.getQueue().size());
        });
        executor.initialize();
        return executor;
    }

    /**
     * 관리자 전체 재집계용. 스레드 하나, 대기열 없음.
     *
     * 전체 재집계는 가게 수만큼 DB를 오가서 요청 스레드에 두면 nginx 타임아웃에 걸린다.
     * 동시에 두 번 돌 이유가 없어 하나만 둔다 — 겹치는 요청은 AdminRecomputeService가 먼저 거절하고,
     * 그래도 들어오면 여기서 RejectedExecutionException으로 끝난다(조용히 버리지 않는다).
     */
    @Bean("adminJobExecutor")
    public Executor adminJobExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(1);
        executor.setQueueCapacity(0);
        executor.setThreadNamePrefix("admin-job-");
        executor.initialize();
        return executor;
    }

}
