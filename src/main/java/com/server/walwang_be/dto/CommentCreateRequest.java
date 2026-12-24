package com.server.walwang_be.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * POST /passports/{id}/comments. 최대 50자(12/3 결정). DB 컬럼은 200자 그대로라 나중에 늘리기 쉽다 —
 * 처리방침 "댓글 내용(200자 이내)" 안이다.
 */
public record CommentCreateRequest(@NotBlank @Size(max = CommentCreateRequest.MAX_LENGTH) String content) {

    public static final int MAX_LENGTH = 50;
}
