package com.server.walwang_be.dto;

import com.server.walwang_be.entity.PassportComment;

import java.time.Instant;
import java.util.UUID;

/**
 * 도장 댓글 한 줄.
 * mine = 내가 쓴 댓글(신고 버튼 숨김), deletable = 내가 쓴 댓글이거나 내 도장에 달린 댓글.
 */
public record CommentItemResponse(UUID commentId, UserSummaryResponse author, String content, Instant createdAt,
                                  boolean mine, boolean deletable) {

    public static CommentItemResponse of(PassportComment comment, UUID viewerId, boolean viewerOwnsPassport) {
        boolean mine = comment.getAuthor().getUserId().equals(viewerId);
        return new CommentItemResponse(comment.getCommentId(), UserSummaryResponse.of(comment.getAuthor()),
                comment.getContent(), comment.getCreatedAt(), mine, mine || viewerOwnsPassport);
    }
}
