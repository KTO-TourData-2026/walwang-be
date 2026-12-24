package com.server.walwang_be.dto;

import org.springframework.data.domain.Slice;

import java.util.List;
import java.util.function.Function;

/**
 * 신규 목록 API 공통 응답: { "items": [], "hasNext": false }.
 *
 * 전체 개수는 세지 않는다(Slice) — 다음 쪽이 있는지만 알면 무한 스크롤이 된다.
 * 기존 목록 API(배열 응답)는 앱 호환 때문에 그대로 둔다.
 */
public record SliceResponse<T>(List<T> items, boolean hasNext) {

    public static <E, T> SliceResponse<T> of(Slice<E> slice, Function<E, T> mapper) {
        return new SliceResponse<>(slice.getContent().stream().map(mapper).toList(), slice.hasNext());
    }
}
