package com.server.walwang_be.repo;

import com.server.walwang_be.entity.BlindStatus;
import com.server.walwang_be.entity.PassportComment;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 관리자 페이지의 도장 댓글 신고 조회 (KAN-47). 리뷰 신고(AdminModerationQueryRepository)와 같은 규칙이다 —
 * 신고자(reporter)는 어떤 쿼리에서도 꺼내지 않고, 목록에는 댓글 본문을 싣지 않는다.
 */
public interface AdminCommentModerationQueryRepository extends Repository<PassportComment, UUID> {

    interface ReportedCommentRow {
        UUID getCommentId();

        Long getReportCount();

        Instant getLastReportedAt();

        BlindStatus getBlindStatus();

        Instant getBlindedAt();

        Instant getCreatedAt();

        String getNickname();
    }

    interface ReasonCount {
        String getReason();

        Long getCount();

        Instant getLastReportedAt();
    }

    /** 신고 많은 순, 같으면 최근 신고 순, 마지막으로 commentId 로 순서를 고정한다. */
    @Query(value = """
            select c.commentId as commentId, count(cr) as reportCount,
                   max(cr.createdAt) as lastReportedAt,
                   c.blindStatus as blindStatus, c.blindedAt as blindedAt,
                   c.createdAt as createdAt, u.nickname as nickname
              from CommentReport cr
              join cr.comment c
              join c.author u
             group by c.commentId, c.blindStatus, c.blindedAt, c.createdAt, u.nickname
             order by count(cr) desc, max(cr.createdAt) desc, c.commentId
            """,
            countQuery = "select count(distinct cr.comment) from CommentReport cr")
    Page<ReportedCommentRow> findReportedComments(Pageable pageable);

    @Query("""
            select cr.reason as reason, count(cr) as count, max(cr.createdAt) as lastReportedAt
              from CommentReport cr
             where cr.comment.commentId = :commentId
             group by cr.reason
             order by count(cr) desc, max(cr.createdAt) desc
            """)
    List<ReasonCount> reasonsOf(@Param("commentId") UUID commentId);

    /** 상세와 블라인드 처리가 함께 쓴다. 작성자와 도장(가게)을 같이 끌어온다. */
    @Query("""
            select c from PassportComment c join fetch c.author join fetch c.passport p join fetch p.store
             where c.commentId = :commentId
            """)
    Optional<PassportComment> findForModeration(@Param("commentId") UUID commentId);

    @Query("select count(cr) from CommentReport cr where cr.comment.commentId = :commentId")
    long countReports(@Param("commentId") UUID commentId);
}
