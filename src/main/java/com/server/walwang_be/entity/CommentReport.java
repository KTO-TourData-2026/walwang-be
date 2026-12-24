package com.server.walwang_be.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;

import java.time.Instant;
import java.util.UUID;

/**
 * 댓글 신고. ReviewReport 와 같은 규칙이다.
 *
 * (comment_id, reporter_id)에 unique — 한 사람이 같은 댓글을 여러 번 신고해 수를 부풀리지 못하게.
 * 신고가 곧 블라인드는 아니다. 노출 여부는 PassportComment.blindStatus 가 따로 정한다.
 *
 * 댓글·신고자가 지워지면 DB 가 함께 지운다(ON DELETE CASCADE).
 */
@Entity
@Table(name = "comment_reports",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_comment_reports_comment_reporter",
                columnNames = {"comment_id", "reporter_id"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CommentReport {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "report_id")
    private UUID reportId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "comment_id", nullable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    private PassportComment comment;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "reporter_id", nullable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    private User reporter;

    @Column(nullable = false, length = 50)
    private String reason;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Builder
    private CommentReport(PassportComment comment, User reporter, String reason) {
        this.comment = comment;
        this.reporter = reporter;
        this.reason = reason;
        this.createdAt = Instant.now();
    }
}
