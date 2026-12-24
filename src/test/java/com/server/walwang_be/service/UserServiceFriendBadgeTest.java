package com.server.walwang_be.service;

import com.server.walwang_be.entity.FriendRequestStatus;
import com.server.walwang_be.entity.User;
import com.server.walwang_be.repo.FriendRequestRepository;
import com.server.walwang_be.repo.FriendshipRepository;
import com.server.walwang_be.repo.PassportRepository;
import com.server.walwang_be.repo.ReviewRepository;
import com.server.walwang_be.repo.SavedStoreRepository;
import com.server.walwang_be.repo.UserRepository;
import com.server.walwang_be.repo.UserSocialAccountRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;

/** KAN-165 GET /user/me 의 hasUnreadFriendRequest — 받은 요청함을 마지막으로 본 시각 기준. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class UserServiceFriendBadgeTest {

    @Mock UserRepository userRepository;
    @Mock ReviewRepository reviewRepository;
    @Mock PassportRepository passportRepository;
    @Mock SavedStoreRepository savedStoreRepository;
    @Mock FriendshipRepository friendshipRepository;
    @Mock FriendRequestRepository friendRequestRepository;
    @Mock UserSocialAccountRepository userSocialAccountRepository;
    @InjectMocks UserService userService;

    private final UUID userId = UUID.randomUUID();

    @Test
    void 한_번도_안_봤으면_대기_요청이_있을_때_true() {
        givenUser(null);
        given(friendRequestRepository.existsByAddressee_UserIdAndStatus(userId, FriendRequestStatus.PENDING))
                .willReturn(true);

        assertThat(userService.findMe(userId, false).hasUnreadFriendRequest()).isTrue();
    }

    @Test
    void 본_뒤에_새_요청이_없으면_false() {
        Instant seenAt = Instant.parse("2026-12-20T00:00:00Z");
        givenUser(seenAt);
        given(friendRequestRepository.existsByAddressee_UserIdAndStatusAndCreatedAtAfter(
                userId, FriendRequestStatus.PENDING, seenAt)).willReturn(false);
        // 본 시각 이전 요청은 남아 있어도 배지를 띄우지 않는다
        given(friendRequestRepository.existsByAddressee_UserIdAndStatus(userId, FriendRequestStatus.PENDING))
                .willReturn(true);

        assertThat(userService.findMe(userId, false).hasUnreadFriendRequest()).isFalse();
    }

    @Test
    void 본_뒤에_새_요청이_오면_true() {
        Instant seenAt = Instant.parse("2026-12-20T00:00:00Z");
        givenUser(seenAt);
        given(friendRequestRepository.existsByAddressee_UserIdAndStatusAndCreatedAtAfter(
                userId, FriendRequestStatus.PENDING, seenAt)).willReturn(true);

        assertThat(userService.findMe(userId, false).hasUnreadFriendRequest()).isTrue();
    }

    private void givenUser(Instant seenAt) {
        User user = User.builder().email("me@example.com").password("hash").nickname("멍멍").build();
        set(user, "userId", userId);
        set(user, "friendRequestsSeenAt", seenAt);
        given(userRepository.findById(userId)).willReturn(Optional.of(user));
    }

    private static void set(User user, String field, Object value) {
        try {
            var f = User.class.getDeclaredField(field);
            f.setAccessible(true);
            f.set(user, value);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
