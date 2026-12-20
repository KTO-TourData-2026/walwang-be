package com.server.walwang_be.service;

import com.server.walwang_be.entity.FriendshipId;
import com.server.walwang_be.entity.Passport;
import com.server.walwang_be.entity.User;
import com.server.walwang_be.repo.FriendshipRepository;
import com.server.walwang_be.repo.PassportCommentRepository;
import com.server.walwang_be.repo.PassportLikeRepository;
import com.server.walwang_be.repo.PassportRepository;
import com.server.walwang_be.repo.UserBlockRepository;
import com.server.walwang_be.repo.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.UUID;

/**
 * 여권(도장·도장을 만든 사진·일기)을 누가 볼 수 있는지와 도장별 숫자.
 *
 * 공개 범위(약관 제9조 4항)는 여권에만 걸린다. 닉네임·프로필 사진·리뷰 목록·리뷰 수·도장 수는
 * 공개 범위와 상관없이 보인다(제9조 5항). 차단 관계면 어느 쪽이 막았든 상대가 없는 것처럼 404 다.
 *
 * 댓글·좋아요도 "그 도장을 볼 수 있는 사람"만 읽고 쓸 수 있다(제9조의2 4항) — 같은 판단을 쓴다.
 */
@Service
@RequiredArgsConstructor
public class PassportAccessService {

    private final UserRepository userRepository;
    private final UserBlockRepository userBlockRepository;
    private final FriendshipRepository friendshipRepository;
    private final PassportRepository passportRepository;
    private final PassportCommentRepository commentRepository;
    private final PassportLikeRepository likeRepository;

    /** 도장 하나의 숫자. liked 는 보는 사람 자신이 눌렀는지. */
    public record Stats(long commentCount, long likeCount, boolean liked) {
        public static final Stats EMPTY = new Stats(0, 0, false);
    }

    /** 다른 회원. 없거나 차단 관계면 404 — 차단 사실을 드러내지 않는다. */
    @Transactional(readOnly = true)
    public User requireVisibleUser(UUID viewerId, UUID userId) {
        return userRepository.findById(userId)
                .filter(user -> userId.equals(viewerId) || !userBlockRepository.existsBetween(viewerId, userId))
                .orElseThrow(() -> new NoSuchElementException("회원을 찾을 수 없습니다."));
    }

    /** 이 회원의 여권을 볼 수 있는지. 차단 여부는 부르는 쪽이 먼저 404 로 걸렀다고 본다. */
    @Transactional(readOnly = true)
    public boolean canViewPassport(UUID viewerId, User owner) {
        UUID ownerId = owner.getUserId();
        if (ownerId.equals(viewerId)) {
            return true;
        }
        return switch (owner.getProfileVisibility()) {
            case PUBLIC -> true;
            case FRIENDS -> friendshipRepository.existsById(new FriendshipId(viewerId, ownerId));
            case PRIVATE -> false;
        };
    }

    /**
     * 도장 하나를 보거나 댓글·좋아요를 달 수 있는지까지 확인해 돌려준다.
     * 없는 도장·주인과 차단 관계 404 / 공개 범위 밖 403
     */
    @Transactional(readOnly = true)
    public Passport requireViewablePassport(UUID viewerId, UUID passportId) {
        Passport passport = passportRepository.findWithReviewByPassportId(passportId)
                .orElseThrow(() -> new NoSuchElementException("존재하지 않는 도장입니다."));
        User owner = requireVisibleUser(viewerId, passport.getUser().getUserId());
        if (!canViewPassport(viewerId, owner)) {
            throw new AccessDeniedException("공개 범위 밖의 여권입니다.");
        }
        return passport;
    }

    /** 여러 도장의 댓글 수·좋아요 수·내가 눌렀는지. 쿼리 세 번으로 끝낸다(N+1 방지). */
    @Transactional(readOnly = true)
    public Map<UUID, Stats> statsOf(UUID viewerId, Collection<UUID> passportIds) {
        if (passportIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, Long> comments = toCountMap(commentRepository.countByPassportIds(passportIds));
        Map<UUID, Long> likes = toCountMap(likeRepository.countByPassportIds(passportIds));
        Set<UUID> liked = viewerId == null
                ? Set.of()
                : new HashSet<>(likeRepository.findLikedPassportIds(viewerId, passportIds));
        Map<UUID, Stats> stats = new HashMap<>();
        for (UUID id : passportIds) {
            stats.put(id, new Stats(comments.getOrDefault(id, 0L), likes.getOrDefault(id, 0L), liked.contains(id)));
        }
        return stats;
    }

    public Stats statsOf(UUID viewerId, UUID passportId) {
        return statsOf(viewerId, List.of(passportId)).getOrDefault(passportId, Stats.EMPTY);
    }

    private static Map<UUID, Long> toCountMap(List<Object[]> rows) {
        Map<UUID, Long> map = new HashMap<>();
        for (Object[] row : rows) {
            map.put((UUID) row[0], (Long) row[1]);
        }
        return map;
    }
}
