package com.server.walwang_be.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * application.yaml 의 kakao.* 설정.
 *
 * kakao:
 *   app-id: ${KAKAO_APP_ID:}
 *   admin-key: ${KAKAO_ADMIN_KEY:}
 *
 * 백엔드는 카카오 앱을 따로 만들지 않고 프론트가 만든 앱에 멤버로 들어가 같은 앱을 쓴다(KAN-32) —
 * 카카오 회원번호는 앱마다 달라서, 앱이 다르면 같은 사람이어도 회원을 맞출 수 없다.
 *
 * app-id: 받은 카카오 토큰이 우리 앱에서 발급된 것인지 확인한다(KAN-33). 비어 있으면 카카오 로그인 전체를
 *         503으로 막는다 — 확인 없이 받으면 다른 앱의 토큰으로도 로그인이 된다.
 * admin-key: 연결 끊기 호출·연결 끊기 웹훅 검증용(KAN-34·35). 깃·로그 금지, 환경변수로만.
 */
@ConfigurationProperties(prefix = "kakao")
public record KakaoProperties(
        String appId,
        String adminKey,
        String baseUrl,
        Duration timeout
) {
    private static final String DEFAULT_BASE_URL = "https://kapi.kakao.com";
    /** 사용자가 로그인 버튼을 누르고 기다리는 요청이라 짧게 잡는다. */
    private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(3);

    public String baseUrlOrDefault() {
        return baseUrl == null || baseUrl.isBlank() ? DEFAULT_BASE_URL : baseUrl;
    }

    public Duration timeoutOrDefault() {
        return timeout == null ? DEFAULT_TIMEOUT : timeout;
    }

    public boolean configured() {
        return appId != null && !appId.isBlank();
    }

    /** 연결 끊기 호출·웹훅 검증에 필요하다. 없으면 두 기능 모두 동작하지 않는다. */
    public boolean adminConfigured() {
        return configured() && adminKey != null && !adminKey.isBlank();
    }
}
