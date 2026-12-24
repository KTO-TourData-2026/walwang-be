package com.server.walwang_be.service;

import com.server.walwang_be.dto.FriendCodeLookupResponse;
import com.server.walwang_be.dto.FriendItemResponse;
import com.server.walwang_be.dto.FriendRequestCreateRequest;
import com.server.walwang_be.dto.FriendRequestCreateResponse;
import com.server.walwang_be.dto.FriendRequestItemResponse;
import com.server.walwang_be.dto.SliceResponse;
import com.server.walwang_be.entity.FriendCode;
import com.server.walwang_be.entity.FriendRelation;
import com.server.walwang_be.entity.FriendRequest;
import com.server.walwang_be.entity.FriendRequestStatus;
import com.server.walwang_be.entity.Friendship;
import com.server.walwang_be.entity.FriendshipId;
import com.server.walwang_be.entity.User;
import com.server.walwang_be.repo.FriendRequestRepository;
import com.server.walwang_be.repo.FriendshipRepository;
import com.server.walwang_be.repo.PassportRepository;
import com.server.walwang_be.repo.RequestRateLimiter;
import com.server.walwang_be.repo.UserBlockRepository;
import com.server.walwang_be.repo.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Slice;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 친구 (KAN-43) — 친구 코드 조회, 요청·수락·거절·취소, 친구 목록·끊기.
 *
 * 차단 관계면 상대가 없는 것처럼 404 다(두 방향 모두). 공개 범위와 상관없이 요청할 수 있다 —
 * 친구가 돼도 PRIVATE 회원의 여권은 보이지 않는다(약관 제9조의2 3항).
 *
 * 수락하면 요청 행은 지우고 친구 관계(양방향 2행)로 바꾼다 — 처리방침 4조 "수락된 요청은 친구 관계로 전환".
 * 거절·취소는 상태만 바꾸고 30일 뒤 FriendRequestCleanupScheduler 가 지운다.
 */
@Service
@RequiredArgsConstructor
public class FriendService {

    /** 친구 코드 조회. 코드 공간이 커서(31^8) 이 정도면 무작위 대입이 의미가 없다. */
    static final int FRIEND_CODE_LOOKUP_LIMIT = 30;
    static final Duration FRIEND_CODE_LOOKUP_WINDOW = Duration.ofHours(1);
    /** 친구 요청 (신규기능 정리 8장 초안: 사용자당 1일 50건). */
    static final int FRIEND_REQUEST_LIMIT = 50;
    static final Duration FRIEND_REQUEST_WINDOW = Duration.ofHours(24);

    private static final Pattern FRIEND_CODE_FORMAT =
            Pattern.compile("[" + FriendCode.ALPHABET + "]{" + FriendCode.LENGTH + "}");

    private final UserRepository userRepository;
    private final FriendRequestRepository friendRequestRepository;
    private final FriendshipRepository friendshipRepository;
    private final UserBlockRepository userBlockRepository;
    private final PassportRepository passportRepository;
    private final RequestRateLimiter rateLimiter;

    /** 관계와, 대기 중 요청이 있으면 그 ID. 작성자 프로필(KAN-42)도 같은 판단을 쓴다. */
    public record RelationView(FriendRelation relation, UUID friendRequestId) {
    }

    // ── 친구 코드 조회 ─────────────────────────────────────

    /** GET /users/by-friend-code/{friendCode}. 없거나 차단 관계면 404, 한도를 넘으면 429. */
    @Transactional(readOnly = true)
    public FriendCodeLookupResponse findByFriendCode(UUID me, String friendCode) {
        // 한도는 대상을 찾기 전에 센다 — 없는 코드를 찔러 보는 것도 한 번이다.
        requireWithinLimit("friend-code", me, FRIEND_CODE_LOOKUP_LIMIT, FRIEND_CODE_LOOKUP_WINDOW,
                "친구 코드 조회가 너무 많습니다. 잠시 후 다시 시도해 주세요.");
        User target = findVisibleByCode(me, friendCode);
        return FriendCodeLookupResponse.of(target, relationOf(me, target.getUserId()).relation());
    }

    // ── 요청 ─────────────────────────────────────────────

    /**
     * POST /friends/requests.
     * 상대가 먼저 보낸 대기 요청이 있으면 새로 만들지 않고 그 요청을 수락한다(ACCEPTED).
     * 400 자기 자신·대상 지정 오류 / 404 없음·차단 / 409 이미 친구·이미 요청함 / 429
     */
    @Transactional
    public FriendRequestCreateResponse sendRequest(UUID me, FriendRequestCreateRequest request) {
        boolean byId = request.targetUserId() != null;
        boolean byCode = request.friendCode() != null && !request.friendCode().isBlank();
        if (byId == byCode) {
            throw new IllegalArgumentException("targetUserId 와 friendCode 중 하나만 보내 주세요.");
        }
        if (byId && request.targetUserId().equals(me)) {
            throw new IllegalArgumentException("자기 자신에게는 친구 요청을 보낼 수 없습니다.");
        }
        requireWithinLimit("friend-request", me, FRIEND_REQUEST_LIMIT, FRIEND_REQUEST_WINDOW,
                "친구 요청을 너무 많이 보냈습니다. 내일 다시 시도해 주세요.");

        User target = byId ? findVisibleById(me, request.targetUserId()) : findVisibleByCode(me, request.friendCode());
        UUID targetId = target.getUserId();
        if (targetId.equals(me)) {
            throw new IllegalArgumentException("자기 자신에게는 친구 요청을 보낼 수 없습니다.");
        }
        if (friendshipRepository.existsById(new FriendshipId(me, targetId))) {
            throw new IllegalStateException("이미 친구입니다.");
        }

        Optional<FriendRequest> reverse = friendRequestRepository
                .findByRequester_UserIdAndAddressee_UserIdAndStatus(targetId, me, FriendRequestStatus.PENDING);
        if (reverse.isPresent()) {
            UUID requestId = reverse.get().getRequestId();
            becomeFriends(reverse.get());
            return new FriendRequestCreateResponse(requestId, FriendRequestStatus.ACCEPTED);
        }
        if (friendRequestRepository
                .findByRequester_UserIdAndAddressee_UserIdAndStatus(me, targetId, FriendRequestStatus.PENDING)
                .isPresent()) {
            throw new IllegalStateException("이미 친구 요청을 보냈습니다.");
        }

        // 동시에 같은 요청이 두 번 들어오면 부분 unique 인덱스가 막는다 → 409(DataIntegrityViolation).
        FriendRequest saved = friendRequestRepository.save(FriendRequest.builder()
                .requester(userRepository.getReferenceById(me))
                .addressee(target)
                .build());
        return new FriendRequestCreateResponse(saved.getRequestId(), FriendRequestStatus.PENDING);
    }

    /**
     * GET /friends/requests?box=received|sent. 대기 중인 요청만, 최신순.
     * 받은 요청함을 열면 "마지막으로 본 시각"을 지금으로 고친다 → GET /user/me 의 hasUnreadFriendRequest 가 false.
     */
    @Transactional
    public SliceResponse<FriendRequestItemResponse> findRequests(UUID me, String box, int page, int size) {
        PageRequest pageable = PageRequest.of(page, size);
        return switch (box) {
            case "received" -> {
                Slice<FriendRequest> slice = friendRequestRepository.findReceived(me, FriendRequestStatus.PENDING, pageable);
                userRepository.markFriendRequestsSeen(me, Instant.now());
                yield SliceResponse.of(slice, r -> FriendRequestItemResponse.of(r, r.getRequester()));
            }
            case "sent" -> SliceResponse.of(
                    friendRequestRepository.findSent(me, FriendRequestStatus.PENDING, pageable),
                    r -> FriendRequestItemResponse.of(r, r.getAddressee()));
            default -> throw new IllegalArgumentException("box 는 received 또는 sent 입니다.");
        };
    }

    /** POST /friends/requests/{id}/accept. 받은 사람만. 403 남의 요청 / 404 없음 / 409 이미 처리됨 */
    @Transactional
    public void accept(UUID me, UUID requestId) {
        FriendRequest request = findRequest(requestId);
        if (!request.getAddressee().getUserId().equals(me)) {
            throw new AccessDeniedException("받은 친구 요청만 수락할 수 있습니다.");
        }
        if (!request.isPending()) {
            throw new IllegalStateException("이미 처리된 친구 요청입니다.");
        }
        becomeFriends(request);
    }

    /**
     * DELETE /friends/requests/{id}. 받은 사람이면 거절, 보낸 사람이면 취소.
     * 행은 지우지 않고 상태만 바꾼다(30일 뒤 정리). 403 / 404 / 409 이미 처리됨
     */
    @Transactional
    public void decline(UUID me, UUID requestId) {
        FriendRequest request = findRequest(requestId);
        if (request.getAddressee().getUserId().equals(me)) {
            request.reject();
        } else if (request.getRequester().getUserId().equals(me)) {
            request.cancel();
        } else {
            throw new AccessDeniedException("내가 보내거나 받은 친구 요청만 처리할 수 있습니다.");
        }
    }

    // ── 친구 ─────────────────────────────────────────────

    /** GET /friends. 최근에 친구가 된 순. 도장 수는 공개 범위와 상관없이 준다(약관 제9조 5항). */
    @Transactional(readOnly = true)
    public SliceResponse<FriendItemResponse> findFriends(UUID me, int page, int size) {
        Slice<Friendship> slice = friendshipRepository.findFriends(me, PageRequest.of(page, size));
        List<UUID> friendIds = slice.getContent().stream().map(f -> f.getFriend().getUserId()).toList();
        Map<UUID, Long> stampCounts = friendIds.isEmpty()
                ? Map.of()
                : passportRepository.countByUserIds(friendIds).stream()
                        .collect(Collectors.toMap(row -> (UUID) row[0], row -> (Long) row[1]));
        return SliceResponse.of(slice, f -> {
            User friend = f.getFriend();
            return new FriendItemResponse(friend.getUserId(), friend.getNickname(), friend.getProfileImageUrl(),
                    stampCounts.getOrDefault(friend.getUserId(), 0L).intValue(), f.getCreatedAt());
        });
    }

    /** DELETE /friends/{userId}. 두 행을 함께 지운다. 친구가 아니어도 200(멱등). */
    @Transactional
    public void unfriend(UUID me, UUID friendId) {
        friendshipRepository.deletePair(me, friendId);
    }

    // ── 관계 판단 ─────────────────────────────────────────

    /** 나와 상대의 관계. 차단 여부는 보지 않는다 — 차단이면 부르는 쪽이 먼저 404 로 끝낸다. */
    @Transactional(readOnly = true)
    public RelationView relationOf(UUID me, UUID other) {
        if (me.equals(other)) {
            return new RelationView(FriendRelation.ME, null);
        }
        if (friendshipRepository.existsById(new FriendshipId(me, other))) {
            return new RelationView(FriendRelation.FRIEND, null);
        }
        Optional<FriendRequest> sent = friendRequestRepository
                .findByRequester_UserIdAndAddressee_UserIdAndStatus(me, other, FriendRequestStatus.PENDING);
        if (sent.isPresent()) {
            return new RelationView(FriendRelation.REQUESTED, sent.get().getRequestId());
        }
        return friendRequestRepository
                .findByRequester_UserIdAndAddressee_UserIdAndStatus(other, me, FriendRequestStatus.PENDING)
                .map(received -> new RelationView(FriendRelation.RECEIVED, received.getRequestId()))
                .orElse(new RelationView(FriendRelation.NONE, null));
    }

    // ── 내부 ─────────────────────────────────────────────

    /**
     * 요청을 친구 관계로 바꾼다. 양방향 2행을 같은 시각으로 만들고 요청 행은 지운다.
     * 반대 방향 대기 요청이 동시에 생겨 있었다면 그것도 지운다 — 친구가 된 뒤에 남아 있으면
     * 받은 요청함에 이미 친구인 사람이 뜬다.
     */
    private void becomeFriends(FriendRequest request) {
        User requester = request.getRequester();
        User addressee = request.getAddressee();
        UUID a = requester.getUserId();
        UUID b = addressee.getUserId();

        if (!friendshipRepository.existsById(new FriendshipId(a, b))) {
            Instant now = Instant.now();
            friendshipRepository.save(Friendship.builder().user(requester).friend(addressee).createdAt(now).build());
            friendshipRepository.save(Friendship.builder().user(addressee).friend(requester).createdAt(now).build());
        }
        friendRequestRepository.findByRequester_UserIdAndAddressee_UserIdAndStatus(b, a, FriendRequestStatus.PENDING)
                .ifPresent(friendRequestRepository::delete);
        friendRequestRepository.delete(request);
    }

    private FriendRequest findRequest(UUID requestId) {
        return friendRequestRepository.findById(requestId)
                .orElseThrow(() -> new NoSuchElementException("친구 요청을 찾을 수 없습니다."));
    }

    private User findVisibleById(UUID me, UUID userId) {
        return userRepository.findById(userId)
                .filter(user -> !blocked(me, user.getUserId()))
                .orElseThrow(() -> new NoSuchElementException("회원을 찾을 수 없습니다."));
    }

    /** 코드는 대소문자를 가리지 않고 앞뒤 공백을 무시한다. 형식이 틀리면 찾지도 않고 404. */
    private User findVisibleByCode(UUID me, String friendCode) {
        String code = friendCode == null ? "" : friendCode.strip().toUpperCase(Locale.ROOT);
        if (!FRIEND_CODE_FORMAT.matcher(code).matches()) {
            throw new NoSuchElementException("친구 코드에 해당하는 회원이 없습니다.");
        }
        return userRepository.findByFriendCode(code)
                .filter(user -> user.getUserId().equals(me) || !blocked(me, user.getUserId()))
                .orElseThrow(() -> new NoSuchElementException("친구 코드에 해당하는 회원이 없습니다."));
    }

    private boolean blocked(UUID me, UUID other) {
        return userBlockRepository.existsBetween(me, other);
    }

    private void requireWithinLimit(String bucket, UUID me, int limit, Duration window, String message) {
        if (!rateLimiter.tryAcquire(bucket, me.toString(), limit, window)) {
            throw new RateLimitExceededException(message);
        }
    }
}
