package com.server.walwang_be.service;

import com.server.walwang_be.entity.User;
import com.server.walwang_be.entity.UserBlock;
import com.server.walwang_be.entity.UserBlockId;
import com.server.walwang_be.repo.FriendRequestRepository;
import com.server.walwang_be.repo.FriendshipRepository;
import com.server.walwang_be.repo.UserBlockRepository;
import com.server.walwang_be.repo.UserRepository;
import org.junit.jupiter.api.Test;

import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/** KAN-44 차단: 친구 관계·요청을 함께 지우고, 다시 해도 멱등. */
class BlockServiceTest {

    private final UserRepository userRepository = mock(UserRepository.class);
    private final UserBlockRepository blockRepository = mock(UserBlockRepository.class);
    private final FriendshipRepository friendshipRepository = mock(FriendshipRepository.class);
    private final FriendRequestRepository requestRepository = mock(FriendRequestRepository.class);
    private final BlockService service =
            new BlockService(userRepository, blockRepository, friendshipRepository, requestRepository);

    private final UUID me = UUID.randomUUID();
    private final UUID other = UUID.randomUUID();

    @Test
    void 차단하면_친구_관계와_요청을_지우고_차단을_저장한다() {
        given(userRepository.findById(other)).willReturn(Optional.of(mock(User.class)));

        service.block(me, other);

        verify(friendshipRepository).deletePair(me, other);
        verify(requestRepository).deleteAllBetween(me, other);
        verify(blockRepository).save(any(UserBlock.class));
    }

    @Test
    void 이미_차단했으면_아무것도_하지_않는다() {
        given(userRepository.findById(other)).willReturn(Optional.of(mock(User.class)));
        given(blockRepository.existsById(new UserBlockId(me, other))).willReturn(true);

        service.block(me, other);

        verify(blockRepository, never()).save(any());
    }

    @Test
    void 자기_자신은_400_없는_회원은_404() {
        assertThatThrownBy(() -> service.block(me, me)).isInstanceOf(IllegalArgumentException.class);
        given(userRepository.findById(other)).willReturn(Optional.empty());
        assertThatThrownBy(() -> service.block(me, other)).isInstanceOf(NoSuchElementException.class);
    }

    @Test
    void 차단하지_않은_사람을_해제해도_200() {
        service.unblock(me, other);

        verify(blockRepository, never()).deleteById(any());
    }
}
