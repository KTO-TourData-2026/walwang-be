package com.server.walwang_be.service;

import com.server.walwang_be.entity.BlindStatus;
import com.server.walwang_be.entity.FriendshipId;
import com.server.walwang_be.entity.Passport;
import com.server.walwang_be.entity.PassportComment;
import com.server.walwang_be.entity.PassportLike;
import com.server.walwang_be.entity.PassportLikeId;
import com.server.walwang_be.entity.ProfileVisibility;
import com.server.walwang_be.entity.User;
import com.server.walwang_be.repo.CommentReportRepository;
import com.server.walwang_be.repo.FriendshipRepository;
import com.server.walwang_be.repo.PassportCommentRepository;
import com.server.walwang_be.repo.PassportLikeRepository;
import com.server.walwang_be.repo.PassportRepository;
import com.server.walwang_be.repo.RequestRateLimiter;
import com.server.walwang_be.repo.UserBlockRepository;
import com.server.walwang_be.repo.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/** KAN-42·45·46: 여권 공개 범위, 일기, 댓글·좋아요·신고. */
class PassportSocialTest {

    private final UserRepository userRepository = mock(UserRepository.class);
    private final UserBlockRepository blockRepository = mock(UserBlockRepository.class);
    private final FriendshipRepository friendshipRepository = mock(FriendshipRepository.class);
    private final PassportRepository passportRepository = mock(PassportRepository.class);
    private final PassportCommentRepository commentRepository = mock(PassportCommentRepository.class);
    private final PassportLikeRepository likeRepository = mock(PassportLikeRepository.class);
    private final CommentReportRepository reportRepository = mock(CommentReportRepository.class);
    private final RequestRateLimiter rateLimiter = mock(RequestRateLimiter.class);

    private final PassportAccessService access = new PassportAccessService(userRepository, blockRepository,
            friendshipRepository, passportRepository, commentRepository, likeRepository);
    private final PassportCommentService comments = new PassportCommentService(access, commentRepository,
            likeRepository, reportRepository, userRepository, rateLimiter);
    private final PassportService passports = new PassportService(passportRepository, null, access);

    private final UUID me = UUID.randomUUID();
    private final UUID ownerId = UUID.randomUUID();
    private final UUID passportId = UUID.randomUUID();
    private User owner;
    private Passport passport;

    @BeforeEach
    void setUp() {
        owner = mock(User.class);
        given(owner.getUserId()).willReturn(ownerId);
        given(owner.getProfileVisibility()).willReturn(ProfileVisibility.PUBLIC);
        passport = mock(Passport.class);
        given(passport.getPassportId()).willReturn(passportId);
        given(passport.getUser()).willReturn(owner);
        given(userRepository.findById(ownerId)).willReturn(Optional.of(owner));
        given(passportRepository.findWithReviewByPassportId(passportId)).willReturn(Optional.of(passport));
        given(rateLimiter.tryAcquire(any(), any(), anyInt(), any())).willReturn(true);
    }

    // ---- 공개 범위 (KAN-42) ----

    @Test
    void 친구공개_여권은_친구만_본다() {
        given(owner.getProfileVisibility()).willReturn(ProfileVisibility.FRIENDS);
        assertThat(access.canViewPassport(me, owner)).isFalse();

        given(friendshipRepository.existsById(new FriendshipId(me, ownerId))).willReturn(true);
        assertThat(access.canViewPassport(me, owner)).isTrue();
    }

    @Test
    void 비공개_여권은_본인만_본다() {
        given(owner.getProfileVisibility()).willReturn(ProfileVisibility.PRIVATE);
        assertThat(access.canViewPassport(me, owner)).isFalse();
        assertThat(access.canViewPassport(ownerId, owner)).isTrue();
    }

    @Test
    void 차단_관계면_404_공개범위_밖이면_403() {
        given(blockRepository.existsBetween(me, ownerId)).willReturn(true);
        assertThatThrownBy(() -> access.requireVisibleUser(me, ownerId))
                .isInstanceOf(NoSuchElementException.class);
        assertThatThrownBy(() -> access.requireViewablePassport(me, passportId))
                .isInstanceOf(NoSuchElementException.class);

        given(blockRepository.existsBetween(me, ownerId)).willReturn(false);
        given(owner.getProfileVisibility()).willReturn(ProfileVisibility.PRIVATE);
        assertThatThrownBy(() -> access.requireViewablePassport(me, passportId))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void 도장별_숫자는_없는_도장을_0으로_채운다() {
        UUID other = UUID.randomUUID();
        given(commentRepository.countByPassportIds(any())).willReturn(List.<Object[]>of(new Object[]{passportId, 3L}));
        given(likeRepository.countByPassportIds(any())).willReturn(List.of());
        given(likeRepository.findLikedPassportIds(eq(me), any())).willReturn(List.of(passportId));

        var stats = access.statsOf(me, List.of(passportId, other));

        assertThat(stats.get(passportId)).isEqualTo(new PassportAccessService.Stats(3, 0, true));
        assertThat(stats.get(other)).isEqualTo(PassportAccessService.Stats.EMPTY);
    }

    // ---- 일기 (KAN-45) ----

    @Test
    void 일기는_앞뒤_공백을_지우고_저장한다() {
        passports.writeDiary(ownerId, passportId, "  오늘 산책  ");
        verify(passport).writeDiary("오늘 산책");
    }

    @Test
    void 남의_도장에_일기를_쓰면_403() {
        assertThatThrownBy(() -> passports.writeDiary(me, passportId, "x"))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> passports.deleteDiary(me, passportId))
                .isInstanceOf(AccessDeniedException.class);
        verify(passport, never()).writeDiary(any());
    }

    // ---- 댓글 (KAN-46) ----

    @Test
    void 볼_수_없는_도장에는_댓글을_달_수_없다() {
        given(owner.getProfileVisibility()).willReturn(ProfileVisibility.PRIVATE);
        assertThatThrownBy(() -> comments.createComment(me, passportId, "안녕"))
                .isInstanceOf(AccessDeniedException.class);
        verify(commentRepository, never()).save(any());
    }

    @Test
    void 댓글은_1분_5건을_넘으면_429() {
        given(rateLimiter.tryAcquire(eq("comment"), eq(me.toString()), eq(5), any())).willReturn(false);
        assertThatThrownBy(() -> comments.createComment(me, passportId, "안녕"))
                .isInstanceOf(RateLimitExceededException.class);
        verify(commentRepository, never()).save(any());
    }

    @Test
    void 댓글은_작성자와_도장_주인만_지운다() {
        UUID stranger = UUID.randomUUID();
        UUID commentId = UUID.randomUUID();
        PassportComment comment = commentBy(me, commentId);

        assertThatThrownBy(() -> comments.deleteComment(stranger, commentId))
                .isInstanceOf(AccessDeniedException.class);
        comments.deleteComment(ownerId, commentId);
        comments.deleteComment(me, commentId);
        verify(commentRepository, org.mockito.Mockito.times(2)).delete(comment);
    }

    @Test
    void 내_댓글_신고는_400_두번째_신고는_409() {
        UUID commentId = UUID.randomUUID();
        commentBy(me, commentId);
        given(userRepository.findById(me)).willReturn(Optional.of(mock(User.class)));
        assertThatThrownBy(() -> comments.reportComment(me, commentId, "욕설"))
                .isInstanceOf(IllegalArgumentException.class);

        UUID reporter = UUID.randomUUID();
        given(reportRepository.existsByComment_CommentIdAndReporter_UserId(commentId, reporter)).willReturn(true);
        assertThatThrownBy(() -> comments.reportComment(reporter, commentId, "욕설"))
                .isInstanceOf(IllegalStateException.class);
        verify(reportRepository, never()).save(any());
    }

    @Test
    void 블라인드된_댓글은_신고할_수_없다() {
        UUID commentId = UUID.randomUUID();
        PassportComment comment = commentBy(me, commentId);
        given(comment.getBlindStatus()).willReturn(BlindStatus.BLINDED);
        assertThatThrownBy(() -> comments.reportComment(UUID.randomUUID(), commentId, "욕설"))
                .isInstanceOf(NoSuchElementException.class);
    }

    // ---- 좋아요 (KAN-46) ----

    @Test
    void 좋아요는_멱등이다() {
        given(likeRepository.existsById(new PassportLikeId(passportId, me))).willReturn(true);

        comments.like(me, passportId);

        verify(likeRepository, never()).save(any(PassportLike.class));
    }

    @Test
    void 볼_수_없는_도장에는_좋아요를_누를_수_없다() {
        given(owner.getProfileVisibility()).willReturn(ProfileVisibility.PRIVATE);
        assertThatThrownBy(() -> comments.like(me, passportId)).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void 좋아요_취소는_공개_범위와_상관없이_항상_된다() {
        given(owner.getProfileVisibility()).willReturn(ProfileVisibility.PRIVATE);
        given(likeRepository.existsById(new PassportLikeId(passportId, me))).willReturn(true);

        comments.unlike(me, passportId);

        verify(likeRepository).deleteById(new PassportLikeId(passportId, me));
    }

    @Test
    void 누르지_않은_좋아요를_취소해도_200() {
        comments.unlike(me, passportId);
        verify(likeRepository, never()).deleteById(any());
    }

    private PassportComment commentBy(UUID authorId, UUID commentId) {
        User author = mock(User.class);
        given(author.getUserId()).willReturn(authorId);
        given(userRepository.findById(authorId)).willReturn(Optional.of(author));
        PassportComment comment = mock(PassportComment.class);
        given(comment.getAuthor()).willReturn(author);
        given(comment.getPassport()).willReturn(passport);
        given(comment.getBlindStatus()).willReturn(BlindStatus.NORMAL);
        given(commentRepository.findById(commentId)).willReturn(Optional.of(comment));
        return comment;
    }
}
