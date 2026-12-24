package com.server.walwang_be.dto;

import java.util.UUID;

/** 댓글 신고 목록 한 줄. 본문은 싣지 않는다 — AdminReportListItem 과 같은 이유. */
public record AdminReportedCommentListItem(
        UUID commentId,
        long reportCount,
        String lastReportedAt,
        String status,
        boolean blinded,
        String blindedDays,
        boolean overdue,
        String nickname,
        String createdAt,
        String reasonSummary
) {
}
