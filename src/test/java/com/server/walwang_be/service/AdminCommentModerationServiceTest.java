package com.server.walwang_be.service;

import com.server.walwang_be.entity.AccessAction;
import com.server.walwang_be.entity.BlindStatus;
import com.server.walwang_be.entity.PassportComment;
import com.server.walwang_be.entity.User;
import com.server.walwang_be.repo.AdminCommentModerationQueryRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/** KAN-47 댓글 임시조치: 기록과 상태 변경을 같이, 상태가 맞지 않거나 사유가 없으면 아무것도 하지 않는다. */
class AdminCommentModerationServiceTest {

    private final AdminCommentModerationQueryRepository repository = mock(AdminCommentModerationQueryRepository.class);
    private final AccessLogService accessLogService = mock(AccessLogService.class);
    private final AdminCommentModerationService service = new AdminCommentModerationService(repository, accessLogService);

    private final UUID commentId = UUID.randomUUID();
    private final UUID authorId = UUID.randomUUID();
    private PassportComment comment;

    @BeforeEach
    void setUp() {
        User author = mock(User.class);
        given(author.getUserId()).willReturn(authorId);
        comment = mock(PassportComment.class);
        given(comment.getAuthor()).willReturn(author);
        given(comment.getBlindStatus()).willReturn(BlindStatus.NORMAL);
        given(repository.findForModeration(commentId)).willReturn(Optional.of(comment));
    }

    @Test
    void 블라인드는_기록을_먼저_남기고_상태를_바꾼다() {
        service.blind(commentId, "  욕설  ", "admin", "1.2.3.4");

        InOrder order = inOrder(accessLogService, comment);
        order.verify(accessLogService).recordInCurrentTransaction(eq("admin"), eq("1.2.3.4"),
                eq(AccessAction.BLIND_COMMENT), eq(authorId), contains("사유: 욕설"));
        order.verify(comment).blind();
    }

    @Test
    void 사유가_없으면_DB를_읽지_않는다() {
        assertThatThrownBy(() -> service.blind(commentId, " ", "admin", "ip"))
                .isInstanceOf(AdminModerationService.ModerationRejected.class);
        verifyNoInteractions(repository, accessLogService);
    }

    @Test
    void 이미_가려진_댓글은_다시_가리지_않고_정상_댓글은_해제하지_않는다() {
        assertThatThrownBy(() -> service.unblind(commentId, "이의제기", "admin", "ip"))
                .isInstanceOf(AdminModerationService.ModerationRejected.class);

        given(comment.getBlindStatus()).willReturn(BlindStatus.BLINDED);
        assertThatThrownBy(() -> service.blind(commentId, "욕설", "admin", "ip"))
                .isInstanceOf(AdminModerationService.ModerationRejected.class);

        verify(accessLogService, never()).recordInCurrentTransaction(any(), any(), any(), any(), any());
    }

    @Test
    void 신고_없는_댓글은_상세를_열지_않는다() {
        given(repository.countReports(commentId)).willReturn(0L);
        assertThatThrownBy(() -> service.getReportedComment(commentId))
                .isInstanceOf(NoSuchElementException.class);
    }
}
