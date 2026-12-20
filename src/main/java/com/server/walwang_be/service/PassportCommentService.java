package com.server.walwang_be.service;

import com.server.walwang_be.dto.CommentCreateResponse;
import com.server.walwang_be.dto.CommentItemResponse;
import com.server.walwang_be.dto.LikeResponse;
import com.server.walwang_be.dto.SliceResponse;
import com.server.walwang_be.entity.BlindStatus;
import com.server.walwang_be.entity.CommentReport;
import com.server.walwang_be.entity.Passport;
import com.server.walwang_be.entity.PassportComment;
import com.server.walwang_be.entity.PassportLike;
import com.server.walwang_be.entity.PassportLikeId;
import com.server.walwang_be.repo.CommentReportRepository;
import com.server.walwang_be.repo.PassportCommentRepository;
import com.server.walwang_be.repo.PassportLikeRepository;
import com.server.walwang_be.repo.RequestRateLimiter;
import com.server.walwang_be.repo.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.NoSuchElementException;
import java.util.UUID;

/**
 * 도장 댓글·좋아요·댓글 신고 (KAN-46).
 *
 * 그 도장을 볼 수 있는 사람만 읽고 쓴다(PassportAccessService). 댓글은 작성자와 도장 주인이 지울 수 있다.
 * 신고는 자동 블라인드 없이 관리자 콘솔에서 처리한다(KAN-47).
 * 좋아요는 멱등이고, 응답에는 개수와 내가 눌렀는지만 담는다.
 */
@Service
@RequiredArgsConstructor
public class PassportCommentService {

    /** 신규기능 정리 8장: 댓글 1분 5건, 신고 1시간 20건. */
    static final int COMMENT_LIMIT = 5;
    static final Duration COMMENT_WINDOW = Duration.ofMinutes(1);
    static final int REPORT_LIMIT = 20;
    static final Duration REPORT_WINDOW = Duration.ofHours(1);

    private final PassportAccessService access;
    private final PassportCommentRepository commentRepository;
    private final PassportLikeRepository likeRepository;
    private final CommentReportRepository reportRepository;
    private final UserRepository userRepository;
    private final RequestRateLimiter rateLimiter;

    /** GET /passports/{id}/comments. 오래된 순. 블라인드·차단 관계 작성자 댓글 제외. */
    @Transactional(readOnly = true)
    public SliceResponse<CommentItemResponse> findComments(UUID viewerId, UUID passportId, int page, int size) {
        Passport passport = access.requireViewablePassport(viewerId, passportId);
        boolean ownsPassport = passport.getUser().getUserId().equals(viewerId);
        return SliceResponse.of(commentRepository.findVisible(passportId, viewerId, PageRequest.of(page, size)),
                c -> CommentItemResponse.of(c, viewerId, ownsPassport));
    }

    /** POST /passports/{id}/comments. 403 볼 수 없음 / 404 / 429 1분 5건 */
    @Transactional
    public CommentCreateResponse createComment(UUID viewerId, UUID passportId, String content) {
        Passport passport = access.requireViewablePassport(viewerId, passportId);
        if (!rateLimiter.tryAcquire("comment", viewerId.toString(), COMMENT_LIMIT, COMMENT_WINDOW)) {
            throw new RateLimitExceededException("댓글을 너무 빨리 쓰고 있습니다. 잠시 후 다시 시도해 주세요.");
        }
        PassportComment saved = commentRepository.save(PassportComment.builder()
                .passport(passport)
                .author(userRepository.getReferenceById(viewerId))
                .content(content.strip())
                .build());
        return new CommentCreateResponse(saved.getCommentId());
    }

    /** DELETE /comments/{id}. 작성자·도장 주인만. 403 / 404 */
    @Transactional
    public void deleteComment(UUID viewerId, UUID commentId) {
        PassportComment comment = findComment(commentId);
        boolean author = comment.getAuthor().getUserId().equals(viewerId);
        boolean owner = comment.getPassport().getUser().getUserId().equals(viewerId);
        if (!author && !owner) {
            throw new AccessDeniedException("내가 쓴 댓글이나 내 도장에 달린 댓글만 지울 수 있습니다.");
        }
        commentRepository.delete(comment);
    }

    /**
     * POST /comments/{id}/reports. 400 내 댓글 / 404 없음·볼 수 없는 댓글 / 409 이미 신고함 / 429
     * 블라인드된 댓글도 404 다 — 목록에 보이지 않는 댓글을 신고할 일은 없다.
     */
    @Transactional
    public void reportComment(UUID viewerId, UUID commentId, String reason) {
        PassportComment comment = findComment(commentId);
        if (comment.getBlindStatus() != BlindStatus.NORMAL) {
            throw new NoSuchElementException("댓글을 찾을 수 없습니다.");
        }
        access.requireViewablePassport(viewerId, comment.getPassport().getPassportId());
        access.requireVisibleUser(viewerId, comment.getAuthor().getUserId());
        if (comment.getAuthor().getUserId().equals(viewerId)) {
            throw new IllegalArgumentException("내 댓글은 신고할 수 없습니다.");
        }
        if (reportRepository.existsByComment_CommentIdAndReporter_UserId(commentId, viewerId)) {
            throw new IllegalStateException("이미 신고한 댓글입니다.");
        }
        if (!rateLimiter.tryAcquire("report", viewerId.toString(), REPORT_LIMIT, REPORT_WINDOW)) {
            throw new RateLimitExceededException("신고가 너무 많습니다. 잠시 후 다시 시도해 주세요.");
        }
        // 동시에 두 번 오면 uk_comment_reports_comment_reporter 가 막는다 → 409
        reportRepository.save(CommentReport.builder()
                .comment(comment)
                .reporter(userRepository.getReferenceById(viewerId))
                .reason(reason.strip())
                .build());
    }

    /** POST /passports/{id}/likes. 멱등. 403 / 404 */
    @Transactional
    public LikeResponse like(UUID viewerId, UUID passportId) {
        Passport passport = access.requireViewablePassport(viewerId, passportId);
        if (!likeRepository.existsById(new PassportLikeId(passportId, viewerId))) {
            likeRepository.save(PassportLike.builder()
                    .passport(passport)
                    .user(userRepository.getReferenceById(viewerId))
                    .build());
            likeRepository.flush();
        }
        return new LikeResponse(likeRepository.countByPassport_PassportId(passportId), true);
    }

    /** DELETE /passports/{id}/likes. 멱등. 누르지 않았어도 200. */
    @Transactional
    public LikeResponse unlike(UUID viewerId, UUID passportId) {
        access.requireViewablePassport(viewerId, passportId);
        PassportLikeId id = new PassportLikeId(passportId, viewerId);
        if (likeRepository.existsById(id)) {
            likeRepository.deleteById(id);
            likeRepository.flush();
        }
        return new LikeResponse(likeRepository.countByPassport_PassportId(passportId), false);
    }

    private PassportComment findComment(UUID commentId) {
        return commentRepository.findById(commentId)
                .orElseThrow(() -> new NoSuchElementException("댓글을 찾을 수 없습니다."));
    }
}
