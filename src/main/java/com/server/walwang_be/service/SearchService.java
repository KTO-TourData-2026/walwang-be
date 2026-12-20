package com.server.walwang_be.service;

import com.server.walwang_be.client.TagParseClient;
import com.server.walwang_be.dto.SearchParseResponse;
import com.server.walwang_be.entity.StoreTag;
import com.server.walwang_be.repo.RequestRateLimiter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 자연어 검색 (KAN-50). 문장을 AI 서버로 넘겨 태그 코드를 받고, 우리가 아는 태그만 돌려준다.
 *
 * 사용자 ID 는 AI 서버에 보내지 않는다(요청 제한 키로만 쓴다). 문장은 로그에 남기지 않는다.
 * 트랜잭션이 없다 — DB 를 쓰지 않는다.
 */
@Service
@RequiredArgsConstructor
public class SearchService {

    /** 신규기능 정리 8장: 사용자당 1분 5회·1일 50회. */
    static final int PER_MINUTE = 5;
    static final int PER_DAY = 50;

    private static final Map<String, StoreTag> TAGS_BY_CODE = Arrays.stream(StoreTag.values())
            .collect(Collectors.toMap(StoreTag::code, Function.identity()));

    private final TagParseClient tagParseClient;
    private final RequestRateLimiter rateLimiter;

    /** 200 / 422 태그를 못 찾음 / 429 / 503 AI 장애 */
    public SearchParseResponse parse(UUID userId, String query) {
        if (!rateLimiter.tryAcquire("search-minute", userId.toString(), PER_MINUTE, Duration.ofMinutes(1))
                || !rateLimiter.tryAcquire("search-day", userId.toString(), PER_DAY, Duration.ofDays(1))) {
            throw new RateLimitExceededException("검색을 너무 많이 했습니다. 잠시 후 다시 시도해 주세요.");
        }

        // 허용된 태그 코드만 통과시킨다. 순서는 AI 가 준 대로, 중복은 뺀다.
        Set<StoreTag> tags = tagParseClient.parse(query.strip()).stream()
                .map(code -> Optional.ofNullable(code == null ? null : TAGS_BY_CODE.get(code.strip())))
                .flatMap(Optional::stream)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        if (tags.isEmpty()) {
            throw new TagParseClient.UnparseableException("문장에서 태그를 찾지 못했습니다. 태그를 직접 골라 주세요.");
        }
        return new SearchParseResponse(tags.stream()
                .map(tag -> new SearchParseResponse.Tag(tag.code(), tag.label()))
                .toList());
    }
}
