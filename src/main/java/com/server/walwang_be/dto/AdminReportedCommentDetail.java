package com.server.walwang_be.dto;

import java.util.List;
import java.util.UUID;

/** 신고된 댓글 상세. 이 화면만 댓글 본문을 보여준다. */
public record AdminReportedCommentDetail(
        UUID commentId,
        UUID authorUserId,
        String nickname,
        String storeName,
        String createdAt,
        String content,
        String status,
        boolean blinded,
        String blindedAt,
        String blindedDays,
        boolean overdue,
        long reportCount,
        List<AdminReportedReviewDetail.ReasonRow> reasons
) {
}
