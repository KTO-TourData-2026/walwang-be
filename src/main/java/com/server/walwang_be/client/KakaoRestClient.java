package com.server.walwang_be.client;

import com.server.walwang_be.config.KakaoProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * KakaoClient 실제 구현.
 *
 * 카카오는 토큰이 없거나 만료되면 401(code -401)을 준다. 4xx 는 모두 "이 토큰은 못 쓴다"로 보고 401,
 * 5xx·연결 실패·시간 초과는 503 으로 나눈다 — 앞의 것은 다시 로그인해야 하고, 뒤의 것은 잠시 뒤 재시도하면 된다.
 *
 * 카카오 토큰과 응답 본문(이메일)은 어떤 경로로도 로그에 남기지 않는다.
 */
@Slf4j
@Component
public class KakaoRestClient implements KakaoClient {

    private static final String INVALID_TOKEN = "카카오 로그인 정보가 올바르지 않습니다. 다시 로그인해 주세요.";
    private static final String UNAVAILABLE = "카카오 서버에 연결할 수 없습니다. 잠시 후 다시 시도해 주세요.";

    private final RestClient restClient;
    private final ObjectMapper objectMapper;

    public KakaoRestClient(KakaoProperties properties, ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;

        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout((int) properties.timeoutOrDefault().toMillis());
        factory.setReadTimeout((int) properties.timeoutOrDefault().toMillis());

        this.restClient = RestClient.builder()
                .baseUrl(properties.baseUrlOrDefault())
                .requestFactory(factory)
                .build();
    }

    @Override
    public TokenInfo tokenInfo(String kakaoAccessToken) {
        JsonNode body = get("/v1/user/access_token_info", kakaoAccessToken);
        long userId = body.path("id").asLong(0);
        long appId = body.path("app_id").asLong(0);
        if (userId == 0 || appId == 0) {
            throw new UnavailableException(UNAVAILABLE);
        }
        return new TokenInfo(userId, appId);
    }

    @Override
    public KakaoUser me(String kakaoAccessToken) {
        JsonNode body = get("/v2/user/me", kakaoAccessToken);
        long id = body.path("id").asLong(0);
        if (id == 0) {
            throw new UnavailableException(UNAVAILABLE);
        }
        JsonNode account = body.path("kakao_account");
        String email = account.path("email").asString("");
        return new KakaoUser(
                id,
                email.isBlank() ? null : email,
                account.path("is_email_valid").asBoolean(false),
                account.path("is_email_verified").asBoolean(false));
    }

    private JsonNode get(String path, String kakaoAccessToken) {
        String raw;
        try {
            raw = restClient.get()
                    .uri(path)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + kakaoAccessToken)
                    .retrieve()
                    .body(String.class);
        } catch (HttpClientErrorException e) {
            // 상태 코드만 남긴다. 본문에는 카카오 오류 코드뿐이지만 습관적으로 찍지 않는다.
            log.info("카카오 토큰 거절 path={} status={}", path, e.getStatusCode().value());
            throw new InvalidTokenException(INVALID_TOKEN);
        } catch (RestClientException e) {
            log.warn("카카오 API 호출 실패 path={} cause={}", path, e.getClass().getSimpleName());
            throw new UnavailableException(UNAVAILABLE, e);
        }
        try {
            return objectMapper.readTree(raw == null ? "{}" : raw);
        } catch (RuntimeException e) {
            log.warn("카카오 응답을 읽지 못했습니다 path={}", path);
            throw new UnavailableException(UNAVAILABLE, e);
        }
    }
}
