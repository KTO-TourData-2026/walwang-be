package com.server.walwang_be.client;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.server.walwang_be.config.AiProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * POST /internal/embedding/store 와 /internal/embedding/query 를 호출한다.
 *
 * 타임아웃이 달라 RestClient를 둘로 나눈다 — 갱신은 뒤에서 도는 일이라 여유가 있지만,
 * 기준 벡터는 사용자가 추천 결과를 기다리는 동안 나가는 호출이라 짧게 끊어야 한다.
 */
@Slf4j
public class AiEmbeddingClient implements EmbeddingClient {

    private final RestClient refreshClient;
    private final RestClient queryClient;

    public AiEmbeddingClient(AiProperties properties) {
        this.refreshClient = build(properties.baseUrl(), properties.embeddingTimeoutOrDefault());
        this.queryClient = build(properties.baseUrl(), properties.queryTimeoutOrDefault());
    }

    private RestClient build(String baseUrl, Duration timeout) {
        SimpleClientHttpRequestFactory factory = HttpTimeouts.factory(timeout);

        return RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(factory)
                .build();
    }

    @Override
    public Optional<float[]> store(StoreText store) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", store.name() == null ? "" : store.name());
        body.put("type", store.type() == null ? "" : store.type());
        body.put("tags", store.tags() == null ? List.of() : store.tags());
        body.put("reviews", store.reviews() == null ? List.of() : store.reviews());

        try {
            // AI 서버는 DB를 읽지 않는다. 재료를 다 실어 보내고 벡터만 받는다 — 저장은 우리가 한다.
            EmbeddingResponse response = refreshClient.post()
                    .uri("/internal/embedding/store")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(EmbeddingResponse.class);
            return checked(response, "가게 벡터");

        } catch (RestClientException e) {
            throw new EmbeddingUnavailableException("가게 벡터를 받지 못했습니다.", e);
        }
    }

    @Override
    public Optional<float[]> query(List<String> tags) {
        List<String> codes = tags == null ? List.of() : tags.stream()
                .filter(tag -> tag != null && !tag.isBlank())
                .toList();
        // 빈 태그로 부르면 AI는 400을 준다. 물어볼 것이 없으니 나가지 않는다.
        if (codes.isEmpty()) {
            return Optional.empty();
        }

        try {
            EmbeddingResponse response = queryClient.post()
                    .uri("/internal/embedding/query")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("tags", codes))
                    .retrieve()
                    .body(EmbeddingResponse.class);
            // 길이가 어긋난 벡터를 그대로 넘기면 pgvector가 질의에서 터진다.
            // 추천 전체를 죽이느니 벡터가 없는 셈 치고 거리순으로 간다.
            return checked(response, "기준 벡터");

        } catch (RestClientException e) {
            throw new EmbeddingUnavailableException("기준 벡터를 받지 못했습니다.", e);
        }
    }

    private Optional<float[]> checked(EmbeddingResponse response, String label) {
        float[] embedding = response == null ? null : response.embedding();
        if (embedding == null || embedding.length != DIMENSION) {
            log.warn("{} 차원이 맞지 않습니다: {} (기대 {})",
                    label, embedding == null ? "없음" : embedding.length, DIMENSION);
            return Optional.empty();
        }
        return Optional.of(embedding);
    }

    private record EmbeddingResponse(@JsonProperty("embedding") float[] embedding) {
    }
}
