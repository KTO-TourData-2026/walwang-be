package com.server.walwang_be.client;

import java.util.List;
import java.util.Optional;

/**
 * 임베딩을 다루는 AI 창구. 두 갈래다.
 *
 * store는 가게 정보(이름·업종·상위 태그·최신 리뷰)를 보내 가게 벡터를 받아오는 쪽이다.
 * AI 서버는 DB를 읽지 않는다 — 어떤 리뷰를 넣을지 고르는 것도(블라인드·보류 제외),
 * 받은 벡터를 place_embedding에 넣는 것도 백엔드가 한다.
 *
 * query는 사용자가 고른 태그를 같은 벡터 공간의 한 점으로 바꿔 받아오는 쪽이다.
 * 이 값이 있어야 코스 추천에서 가게를 유사도순으로 줄 세울 수 있다.
 *
 * 태그는 StoreTag로 바꾸지 않고 받은 문자열 그대로 넘긴다 — 우리가 모르는 코드가
 * 하나 섞였다고 추천 요청 전체가 400으로 끝나면 안 된다. 모르는 코드는 AI가 판단한다.
 */
public interface EmbeddingClient {

    /** place_embedding.embedding의 차원. 다른 길이가 오면 pgvector가 질의에서 터진다. */
    int DIMENSION = 1536;

    /**
     * 가게 벡터를 만든다 (POST /internal/embedding/store).
     *
     * @return 1536차원 벡터. 길이가 맞지 않으면 비어 있다 — 저장하면 pgvector가 거절한다
     * @throws EmbeddingUnavailableException AI 장애 (4xx 포함)
     */
    Optional<float[]> store(StoreText store);

    /**
     * 벡터를 만들 재료.
     *
     * @param type    cafe / restaurant / shopping
     * @param tags    태그 코드(QUIET 등), 많이 붙은 순 최대 5개
     * @param reviews 리뷰 본문, 최신순 최대 5개. 블라인드·보류·시연·미인증 리뷰는 넣지 않는다
     */
    record StoreText(String name, String type, List<String> tags, List<String> reviews) {
    }

    /**
     * 태그를 기준 벡터로 바꾼다.
     *
     * @param tags 사용자가 고른 태그 코드. 비어 있으면 부르지 않는다 — AI는 400으로 답한다
     * @return 1536차원 벡터. 태그가 비었거나 길이가 맞지 않으면 비어 있다
     * @throws EmbeddingUnavailableException AI 장애
     */
    Optional<float[]> query(List<String> tags);

    /** 임베딩 서비스 장애. 다음 리뷰가 들어오면 어차피 다시 갱신된다. */
    class EmbeddingUnavailableException extends RuntimeException {
        public EmbeddingUnavailableException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
