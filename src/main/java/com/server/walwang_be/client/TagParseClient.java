package com.server.walwang_be.client;

import java.util.List;

/**
 * 자연어 검색 문장을 태그 코드로 바꾸는 AI 창구 (KAN-50, POST /search/parse).
 *
 * 임베딩을 쓰든 LLM 을 쓰든 AI 서버가 정한다. 백엔드는 문장만 넘기고 태그 코드만 받는다.
 * 사용자 ID 는 보내지 않고, 문장은 어디에도 로그로 남기지 않는다(처리방침).
 *
 * AI 서버 규약 (AI팀 전달용):
 *   POST {ai.base-url}/internal/search/parse
 *   요청  { "query": "조용하고 마당 넓은 카페" }        // 최대 100자
 *   응답  200 { "tags": [ { "code": "NOT_CROWDED", "score": 0.82 } ] }  // StoreTag 코드, 점수 높은 순 최대 5개, 없으면 []
 *         422 해석 실패 / 그 밖의 오류·5초 초과는 장애로 본다
 */
public interface TagParseClient {

    /** @return AI 가 돌려준 태그 코드. 우리가 모르는 코드가 섞일 수 있다 — 부르는 쪽이 거른다 */
    List<String> parse(String query);

    /** 문장에서 태그를 찾지 못했다 → 422. 앱은 태그 직접 선택으로 간다. */
    class UnparseableException extends RuntimeException {
        public UnparseableException(String message) {
            super(message);
        }
    }

    /** AI 서버 장애·시간 초과·미연결 → 503. 앱은 태그 직접 선택으로 간다. */
    class UnavailableException extends RuntimeException {
        public UnavailableException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
