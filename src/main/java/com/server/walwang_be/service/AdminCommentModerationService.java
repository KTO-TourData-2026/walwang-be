package com.server.walwang_be.service;

import com.server.walwang_be.dto.AdminReportedCommentDetail;
import com.server.walwang_be.dto.AdminReportedCommentListItem;
import com.server.walwang_be.dto.AdminReportedReviewDetail;
import com.server.walwang_be.entity.AccessAction;
import com.server.walwang_be.entity.BlindStatus;
import com.server.walwang_be.entity.PassportComment;
import com.server.walwang_be.repo.AdminCommentModerationQueryRepository;
import com.server.walwang_be.repo.AdminCommentModerationQueryRepository.ReasonCount;
import com.server.walwang_be.repo.AdminCommentModerationQueryRepository.ReportedCommentRow;
import com.server.walwang_be.service.AdminModerationService.ModerationRejected;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * 도장 댓글 신고 조회와 임시조치 (KAN-47, 약관 제9조의2, 팀논의안건 16).
 *
 * 리뷰 임시조치(AdminModerationService)와 같은 규칙이다: 접속기록과 상태 변경을 한 트랜잭션에서 커밋하고,
 * 30일이 지나도 서버가 상태를 바꾸지 않는다. 댓글은 점수 집계에 들어가지 않아 재집계가 없다.
 * 앱의 댓글 목록·개수는 NORMAL 만 세므로(PassportCommentRepository) 블라인드하면 바로 사라진다.
 */
@Service
@RequiredArgsConstructor
public class AdminCommentModerationService {

    private static final String BLIND_DETAIL = "댓글 %s 블라인드(약관 제9조의2) — 사유: %s";
    private static final String UNBLIND_DETAIL = "댓글 %s 블라인드 해제 — 사유: %s";

    private final AdminCommentModerationQueryRepository queryRepository;
    private final AccessLogService accessLogService;

    @Transactional(readOnly = true)
    public Page<AdminReportedCommentListItem> listReports(int page) {
        Instant now = Instant.now();
        Page<ReportedCommentRow> rows =
                queryRepository.findReportedComments(PageRequest.of(page, AdminModerationService.PAGE_SIZE));
        return rows.map(row -> new AdminReportedCommentListItem(
                row.getCommentId(),
                row.getReportCount(),
                AdminViewFormats.dateTime(row.getLastReportedAt()),
                AdminModerationService.statusLabel(row.getBlindStatus()),
                row.getBlindStatus() == BlindStatus.BLINDED,
                AdminModerationService.blindedDays(row.getBlindedAt(), now),
                AdminModerationService.overdue(row.getBlindedAt(), now),
                row.getNickname(),
                AdminViewFormats.dateTime(row.getCreatedAt()),
                reasonSummary(queryRepository.reasonsOf(row.getCommentId()))));
    }

    /** 신고된 댓글 상세. 신고가 없는 댓글은 열지 않는다. */
    @Transactional(readOnly = true)
    public AdminReportedCommentDetail getReportedComment(UUID commentId) {
        PassportComment comment = queryRepository.findForModeration(commentId)
                .orElseThrow(() -> new NoSuchElementException("댓글을 찾을 수 없습니다."));
        if (queryRepository.countReports(commentId) == 0) {
            throw new NoSuchElementException("신고된 댓글이 아닙니다.");
        }
        List<ReasonCount> reasons = queryRepository.reasonsOf(commentId);
        Instant now = Instant.now();
        boolean demo = comment.getPassport().isDemo();
        return new AdminReportedCommentDetail(
                comment.getCommentId(),
                comment.getAuthor().getUserId(),
                comment.getAuthor().getNickname(),
                comment.getPassport().getStore().displayName(demo),
                AdminViewFormats.dateTime(comment.getCreatedAt()),
                comment.getContent(),
                AdminModerationService.statusLabel(comment.getBlindStatus()),
                comment.getBlindStatus() == BlindStatus.BLINDED,
                comment.getBlindedAt() == null ? "" : AdminViewFormats.dateTime(comment.getBlindedAt()),
                AdminModerationService.blindedDays(comment.getBlindedAt(), now),
                AdminModerationService.overdue(comment.getBlindedAt(), now),
                reasons.stream().mapToLong(ReasonCount::getCount).sum(),
                reasons.stream()
                        .map(r -> new AdminReportedReviewDetail.ReasonRow(r.getReason(), r.getCount(),
                                AdminViewFormats.dateTime(r.getLastReportedAt())))
                        .toList());
    }

    @Transactional
    public void blind(UUID commentId, String reason, String operator, String ip) {
        apply(commentId, reason, operator, ip, true);
    }

    @Transactional
    public void unblind(UUID commentId, String reason, String operator, String ip) {
        apply(commentId, reason, operator, ip, false);
    }

    private void apply(UUID commentId, String reason, String operator, String ip, boolean blind) {
        String trimmed = reason == null ? "" : reason.strip();
        if (trimmed.isEmpty()) {
            throw new ModerationRejected("처리 사유를 입력하세요. 아무것도 바꾸지 않았습니다.");
        }
        if (trimmed.length() > AdminModerationService.REASON_MAX) {
            throw new ModerationRejected("처리 사유는 " + AdminModerationService.REASON_MAX
                    + "자 이내로 입력하세요. 아무것도 바꾸지 않았습니다.");
        }
        PassportComment comment = queryRepository.findForModeration(commentId)
                .orElseThrow(() -> new NoSuchElementException("댓글을 찾을 수 없습니다."));
        if (blind && comment.getBlindStatus() != BlindStatus.NORMAL) {
            throw new ModerationRejected("정상 노출 중인 댓글만 블라인드할 수 있습니다. 아무것도 바꾸지 않았습니다.");
        }
        if (!blind && comment.getBlindStatus() != BlindStatus.BLINDED) {
            throw new ModerationRejected("블라인드된 댓글만 해제할 수 있습니다. 아무것도 바꾸지 않았습니다.");
        }

        accessLogService.recordInCurrentTransaction(
                operator, ip,
                blind ? AccessAction.BLIND_COMMENT : AccessAction.UNBLIND_COMMENT,
                comment.getAuthor().getUserId(),
                (blind ? BLIND_DETAIL : UNBLIND_DETAIL).formatted(commentId, trimmed));

        if (blind) {
            comment.blind();
        } else {
            comment.unblind();
        }
    }

    private static String reasonSummary(List<ReasonCount> reasons) {
        return reasons.stream()
                .map(r -> r.getCount() > 1 ? "%s (%d건)".formatted(r.getReason(), r.getCount()) : r.getReason())
                .collect(Collectors.joining(", "));
    }
}
