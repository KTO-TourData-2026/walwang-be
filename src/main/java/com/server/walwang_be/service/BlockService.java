package com.server.walwang_be.service;

import com.server.walwang_be.dto.BlockItemResponse;
import com.server.walwang_be.dto.SliceResponse;
import com.server.walwang_be.entity.User;
import com.server.walwang_be.entity.UserBlock;
import com.server.walwang_be.entity.UserBlockId;
import com.server.walwang_be.repo.FriendRequestRepository;
import com.server.walwang_be.repo.FriendshipRepository;
import com.server.walwang_be.repo.UserBlockRepository;
import com.server.walwang_be.repo.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.NoSuchElementException;
import java.util.UUID;

/**
 * 차단 (KAN-44). 행은 한 방향이지만 효과는 양방향이다 — 서로의 프로필·여권·댓글이 404,
 * 가게 리뷰 목록에서 서로의 리뷰가 빠진다.
 *
 * 차단하면 두 사람 사이의 친구 관계와 친구 요청을 지운다(약관 제9조의2 5항).
 * 차단 사실은 상대에게 알리지 않는다 — 상대 쪽 응답은 "없는 회원"과 똑같이 404 다.
 */
@Service
@RequiredArgsConstructor
public class BlockService {

    private final UserRepository userRepository;
    private final UserBlockRepository userBlockRepository;
    private final FriendshipRepository friendshipRepository;
    private final FriendRequestRepository friendRequestRepository;

    /** POST /users/{userId}/block. 이미 차단했어도 200(멱등). 400 자기 자신 / 404 없는 회원 */
    @Transactional
    public void block(UUID me, UUID targetId) {
        if (me.equals(targetId)) {
            throw new IllegalArgumentException("자기 자신은 차단할 수 없습니다.");
        }
        User target = userRepository.findById(targetId)
                .orElseThrow(() -> new NoSuchElementException("회원을 찾을 수 없습니다."));
        if (userBlockRepository.existsById(new UserBlockId(me, targetId))) {
            return;
        }
        friendshipRepository.deletePair(me, targetId);
        friendRequestRepository.deleteAllBetween(me, targetId);
        userBlockRepository.save(UserBlock.builder()
                .blocker(userRepository.getReferenceById(me))
                .blocked(target)
                .build());
    }

    /** DELETE /users/{userId}/block. 차단하지 않았어도 200(멱등). 친구 관계는 되살리지 않는다. */
    @Transactional
    public void unblock(UUID me, UUID targetId) {
        UserBlockId id = new UserBlockId(me, targetId);
        if (userBlockRepository.existsById(id)) {
            userBlockRepository.deleteById(id);
        }
    }

    /** GET /user/me/blocks. 최근 차단 순. */
    @Transactional(readOnly = true)
    public SliceResponse<BlockItemResponse> findBlocks(UUID me, int page, int size) {
        return SliceResponse.of(userBlockRepository.findBlocks(me, PageRequest.of(page, size)),
                b -> new BlockItemResponse(b.getBlocked().getUserId(), b.getBlocked().getNickname(), b.getCreatedAt()));
    }
}
