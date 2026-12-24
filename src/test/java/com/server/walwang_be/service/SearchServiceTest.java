package com.server.walwang_be.service;

import com.server.walwang_be.client.TagParseClient;
import com.server.walwang_be.dto.SearchParseResponse;
import com.server.walwang_be.entity.StoreTag;
import com.server.walwang_be.repo.RequestRateLimiter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/** KAN-50: 허용된 태그만, 못 찾으면 422, 1분 5회·1일 50회, 사용자 ID 는 AI 에 안 보냄. */
class SearchServiceTest {

    private final TagParseClient client = mock(TagParseClient.class);
    private final RequestRateLimiter limiter = mock(RequestRateLimiter.class);
    private final SearchService service = new SearchService(client, limiter);
    private final UUID userId = UUID.randomUUID();
    private final StoreTag known = StoreTag.values()[0];

    @BeforeEach
    void setUp() {
        given(limiter.tryAcquire(any(), any(), anyInt(), any())).willReturn(true);
    }

    @Test
    void 모르는_코드와_중복은_빼고_코드와_이름을_돌려준다() {
        given(client.parse("조용한 카페")).willReturn(Arrays.asList(known.code(), "NO_SUCH_TAG", known.code(), null));

        SearchParseResponse response = service.parse(userId, " 조용한 카페 ");

        assertThat(response.tags()).containsExactly(new SearchParseResponse.Tag(known.code(), known.label()));
        // AI 에는 문장만 간다
        verify(client).parse("조용한 카페");
    }

    @Test
    void 태그를_하나도_못_찾으면_422() {
        given(client.parse(anyString())).willReturn(List.of("NO_SUCH_TAG"));
        assertThatThrownBy(() -> service.parse(userId, "아무 말"))
                .isInstanceOf(TagParseClient.UnparseableException.class);
    }

    @Test
    void 하루_한도를_넘기면_AI를_부르지_않고_429() {
        given(limiter.tryAcquire(eq("search-day"), any(), anyInt(), any())).willReturn(false);
        assertThatThrownBy(() -> service.parse(userId, "카페"))
                .isInstanceOf(RateLimitExceededException.class);
        verify(client, never()).parse(any());
    }
}
