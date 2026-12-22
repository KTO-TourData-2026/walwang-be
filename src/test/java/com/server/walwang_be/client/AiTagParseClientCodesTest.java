package com.server.walwang_be.client;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class AiTagParseClientCodesTest {

    private final JsonMapper objectMapper = JsonMapper.builder().build();

    private List<String> codesOf(String json) {
        AiTagParseClient.Response response = objectMapper.readValue(json, AiTagParseClient.Response.class);
        return AiTagParseClient.codes(response.tags());
    }

    @Test
    void 점수가_붙은_새_응답에서_코드만_순서대로_뽑는다() {
        assertThat(codesOf("""
                {"tags":[{"code":"QUIET","score":0.91},{"code":"WIDE_YARD","score":0.40}]}
                """)).containsExactly("QUIET", "WIDE_YARD");
    }

    @Test
    void 예전_문자열_배열도_읽는다() {
        assertThat(codesOf("""
                {"tags":["NOT_CROWDED","LAWN"]}
                """)).containsExactly("NOT_CROWDED", "LAWN");
    }

    @Test
    void 빈_배열이나_code가_없는_항목은_빠진다() {
        assertThat(codesOf("{\"tags\":[]}")).isEmpty();
        assertThat(codesOf("{\"tags\":[{\"score\":0.5},{\"code\":null},null]}")).isEmpty();
    }
}
