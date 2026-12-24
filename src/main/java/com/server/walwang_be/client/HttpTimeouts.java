package com.server.walwang_be.client;

import org.springframework.http.client.SimpleClientHttpRequestFactory;

import java.time.Duration;

/**
 * 외부 호출 타임아웃 (KAN-75).
 *
 * 연결(connect)과 응답(read)을 따로 둔다. 연결은 상대가 살아 있는지만 보는 단계라 길게 기다릴 이유가 없다 —
 * 예전처럼 둘을 같은 값(OCR 20초)으로 두면, 상대 서버가 죽었을 때 요청 스레드가 20초씩 묶인다.
 * 연결은 최대 2초, 응답은 기능마다 정한 값을 쓴다.
 */
public final class HttpTimeouts {

    public static final Duration CONNECT = Duration.ofSeconds(2);

    private HttpTimeouts() {
    }

    /** read 가 2초보다 짧으면 connect 도 그만큼만 기다린다. */
    public static SimpleClientHttpRequestFactory factory(Duration read) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        Duration connect = read.compareTo(CONNECT) < 0 ? read : CONNECT;
        factory.setConnectTimeout((int) connect.toMillis());
        factory.setReadTimeout((int) read.toMillis());
        return factory;
    }
}
