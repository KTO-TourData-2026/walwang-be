package com.server.walwang_be.client;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.server.walwang_be.config.AiProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.UUID;

/** POST /internal/ocr/verify 를 호출한다. */
@Slf4j
public class AiReceiptOcrClient implements ReceiptOcrClient {

    private final RestClient restClient;

    public AiReceiptOcrClient(AiProperties properties) {
        SimpleClientHttpRequestFactory factory = HttpTimeouts.factory(properties.ocrTimeoutOrDefault());

        this.restClient = RestClient.builder()
                .baseUrl(properties.baseUrl())
                .requestFactory(factory)
                .build();
    }

    @Override
    public OcrResult verify(MultipartFile receipt, UUID storeId, String storeName) {
        MultiValueMap<String, Object> parts = new LinkedMultiValueMap<>();
        parts.add("receipt", toResource(receipt));
        // UUID 객체를 그대로 넣으면 변환기를 못 찾거나 JSON 따옴표가 붙을 수 있다 (KAN-92). 문자열로 보낸다.
        parts.add("store_id", storeId.toString());
        parts.add("store_name", storeName);

        try {
            Response response = restClient.post()
                    .uri("/internal/ocr/verify")
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .body(parts)
                    .retrieve()
                    // AI 서버의 422만 "글자를 못 읽었다"(이용자가 다시 찍으면 되는 일)이다.
                    // 그 밖의 4xx 는 우리가 요청을 잘못 보낸 것이라 이용자에게는 장애(503)로 보인다(KAN-91).
                    // 예전에는 4xx 를 전부 422로 올려, 우리 쪽 버그가 "영수증을 다시 찍으세요"로 보였다.
                    .onStatus(status -> status.value() == 422, (req, res) -> {
                        throw new OcrUnreadableException("영수증에서 상호명을 읽지 못했습니다.");
                    })
                    .onStatus(HttpStatusCode::is4xxClientError, (req, res) -> {
                        log.warn("AI 서버가 OCR 요청을 거절했습니다 status={}", res.getStatusCode().value());
                        throw new OcrUnavailableException("영수증 인증 서비스에 연결하지 못했습니다.", null);
                    })
                    .body(Response.class);

            if (response == null) {
                throw new OcrUnreadableException("영수증에서 상호명을 읽지 못했습니다.");
            }
            ReceiptFields fields = new ReceiptFields(response.businessNumber(), response.transactedAt(),
                    response.approvalNumber(), response.totalAmount());
            return new OcrResult(response.matchedName(), response.similarity(), fields, response.fingerprint());

        } catch (OcrUnreadableException | OcrUnavailableException e) {
            throw e;
        } catch (RestClientException e) {
            throw new OcrUnavailableException("영수증 인증 서비스에 연결하지 못했습니다.", e);
        }
    }

    /** 파일명이 있어야 상대 쪽에서 파트를 파일로 인식한다. */
    private Resource toResource(MultipartFile file) {
        try {
            return new ByteArrayResource(file.getBytes()) {
                @Override
                public String getFilename() {
                    return file.getOriginalFilename() == null ? "receipt" : file.getOriginalFilename();
                }
            };
        } catch (IOException e) {
            throw new IllegalArgumentException("영수증 이미지를 읽을 수 없습니다.", e);
        }
    }

    /**
     * AI 응답. 우리 API는 camelCase지만 AI와 주고받는 규약은 snake_case라
     * 필드마다 @JsonProperty로 이름을 못 박는다 —
     * 우리 쪽 표기 규칙을 바꿔도 이 매핑은 흔들리지 않는다.
     *
     * verified와 receipt_token은 읽지 않는다. 통과 기준과 토큰 발급은 서버가 정한다.
     */
    private record Response(
            @JsonProperty("matched_name") String matchedName,
            @JsonProperty("similarity") double similarity,
            // 영수증 지문 (KAN-52). AI 가 4개 값의 해시를 만들어 보낸다 — 원래 값은 개인정보라 AI 밖으로 나오지 않는다.
            // 4개 중 하나라도 못 읽으면 null. 사진 해시(image_hash)도 오지만 읽지 않는다 — 서버가 같은 바이트로 직접 계산한다.
            @JsonProperty("fingerprint") String fingerprint,
            // 예전 규약의 지문 재료. AI 가 보내지 않으면 null 이다.
            @JsonProperty("business_number") String businessNumber,
            @JsonProperty("transacted_at") String transactedAt,
            @JsonProperty("approval_number") String approvalNumber,
            @JsonProperty("total_amount") String totalAmount
    ) {
    }
}
