package com.server.walwang_be.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 댓글 신고 사유. 리뷰 신고와 같이 50자. */
public record CommentReportRequest(@NotBlank @Size(max = 50) String reason) {
}
