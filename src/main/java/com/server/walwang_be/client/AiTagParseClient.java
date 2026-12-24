package com.server.walwang_be.client;

import com.server.walwang_be.config.AiProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** POST /internal/search/parse 를 호출한다. 문장은 로그에 남기지 않는다. */
@Slf4j
public class AiTagParseClient implements TagParseClient {

    /** 사용자가 화면에서 기다리는 요청이라 짧게 끊는다. 못 받으면 503 → 앱은 태그 직접 선택. */
    static final Duration TIMEOUT = Duration.ofSeconds(5);

    private final RestClient restClient;

    public AiTagParseClient(AiProperties properties) {
        this.restClient = RestClient.builder()
                .baseUrl(properties.baseUrl())
                .requestFactory(HttpTimeouts.factory(TIMEOUT))
                .build();
    }

    @Override
    public List<String> parse(String query) {
        try {
            Response response = restClient.post()
                    .uri("/internal/search/parse")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("query", query))
                    .retrieve()
                    .onStatus(status -> status.value() == HttpStatus.UNPROCESSABLE_CONTENT.value(), (req, res) -> {
                        throw new UnparseableException("문장에서 태그를 찾지 못했습니다.");
                    })
                    .body(Response.class);
            return response == null || response.tags() == null ? List.of() : codes(response.tags());
        } catch (UnparseableException e) {
            throw e;
        } catch (RestClientException e) {
            // 예외 메시지에 요청 본문이 섞일 수 있어 종류만 남긴다.
            log.warn("자연어 검색 AI 호출 실패: {}", e.getClass().getSimpleName());
            throw new UnavailableException("검색 서버가 응답하지 않습니다. 태그를 직접 골라 주세요.", e);
        }
    }

    /**
     * 태그 하나는 { "code": "QUIET", "score": 0.82 } 모양이다 (점수 높은 순, 최대 5개).
     * 예전 규약인 문자열 배열 ["QUIET"]도 그대로 읽는다. 점수는 쓰지 않고 AI 가 준 순서만 지킨다.
     */
    static List<String> codes(List<JsonNode> tags) {
        List<String> codes = new ArrayList<>(tags.size());
        for (JsonNode tag : tags) {
            if (tag == null || tag.isNull()) {
                continue;
            }
            if (tag.isObject()) {
                if (tag.has("code") && !tag.get("code").isNull()) {
                    codes.add(tag.get("code").asString());
                }
            } else {
                codes.add(tag.asString());
            }
        }
        return codes;
    }

    record Response(List<JsonNode> tags) {
    }
}
