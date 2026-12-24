package com.server.walwang_be.service;

import com.server.walwang_be.dto.FriendCodeLookupResponse;
import com.server.walwang_be.dto.FriendItemResponse;
import com.server.walwang_be.dto.FriendRequestCreateRequest;
import com.server.walwang_be.dto.FriendRequestCreateResponse;
import com.server.walwang_be.dto.SliceResponse;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.SliceImpl;
import org.springframework.security.access.AccessDeniedException;

import java.time.Instant;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/** KAN-43 친구. 차단 → 404, 반대 방향 요청 → 바로 친구, 수락 → 요청 행 삭제(처리방침 "친구 관계로 전환"). */
class FriendServiceTest {

    private final UserRepository userRepository = mock(UserRepository.class);
    private final FriendRequestRepository requestRepository = mock(FriendRequestRepository.class);
    private final FriendshipRepository friendshipRepository = mock(FriendshipRepository.class);
    private final UserBlockRepository blockRepository = mock(UserBlockRepository.class);
    private final PassportRepository passportRepository = mock(PassportRepository.class);
    private final RequestRateLimiter rateLimiter = mock(RequestRateLimiter.class);
    private final FriendService service = new FriendService(userRepository, requestRepository, friendshipRepository,
            blockRepository, passportRepository, rateLimiter);

    private final User me = user("나", "AAAAAAAA");
    private final User other = user("상대", "BBBBBBBB");

    @BeforeEach
    void setUp() {
        given(rateLimiter.tryAcquire(anyString(), anyString(), anyInt(), any())).willReturn(true);
        given(userRepository.findById(other.getUserId())).willReturn(Optional.of(other));
        given(userRepository.getReferenceById(me.getUserId())).willReturn(me);
        given(userRepository.findByFriendCode("BBBBBBBB")).willReturn(Optional.of(other));
        given(userRepository.findByFriendCode("AAAAAAAA")).willReturn(Optional.of(me));
        given(requestRepository.save(any(FriendRequest.class))).willAnswer(inv -> withId(inv.getArgument(0)));
    }

    // ── 친구 코드 조회 ─────────────────────────────────

    @Test
    void 친구_코드는_대소문자와_공백을_가리지_않는다() {
        FriendCodeLookupResponse found = service.findByFriendCode(me.getUserId(), " bbbbbbbb ");

        assertThat(found.userId()).isEqualTo(other.getUserId());
        assertThat(found.relation()).isEqualTo(FriendRelation.NONE);
    }

    @Test
    void 형식이_틀린_코드는_찾지도_않고_404() {
        assertThatThrownBy(() -> service.findByFriendCode(me.getUserId(), "BBBB0000"))
                .isInstanceOf(NoSuchElementException.class);
        verify(userRepository, never()).findByFriendCode(anyString());
    }

    @Test
    void 차단_관계면_친구_코드로도_404() {
        given(blockRepository.existsBetween(me.getUserId(), other.getUserId())).willReturn(true);

        assertThatThrownBy(() -> service.findByFriendCode(me.getUserId(), "BBBBBBBB"))
                .isInstanceOf(NoSuchElementException.class);
    }

    @Test
    void 내_코드를_찾으면_ME() {
        assertThat(service.findByFriendCode(me.getUserId(), "AAAAAAAA").relation()).isEqualTo(FriendRelation.ME);
    }

    @Test
    void 조회_한도를_넘으면_대상을_찾기_전에_429() {
        given(rateLimiter.tryAcquire(eq("friend-code"), anyString(), anyInt(), any())).willReturn(false);

        assertThatThrownBy(() -> service.findByFriendCode(me.getUserId(), "BBBBBBBB"))
                .isInstanceOf(RateLimitExceededException.class);
        verify(userRepository, never()).findByFriendCode(anyString());
    }

    // ── 요청 ─────────────────────────────────────────

    @Test
    void 대상을_둘_다_보내거나_안_보내면_400() {
        assertThatThrownBy(() -> service.sendRequest(me.getUserId(), new FriendRequestCreateRequest(null, null)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.sendRequest(me.getUserId(),
                new FriendRequestCreateRequest(other.getUserId(), "BBBBBBBB")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 자기_자신에게는_400() {
        assertThatThrownBy(() -> service.sendRequest(me.getUserId(),
                new FriendRequestCreateRequest(me.getUserId(), null)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.sendRequest(me.getUserId(), new FriendRequestCreateRequest(null, "aaaaaaaa")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 차단_관계면_요청도_404() {
        given(blockRepository.existsBetween(me.getUserId(), other.getUserId())).willReturn(true);

        assertThatThrownBy(() -> service.sendRequest(me.getUserId(),
                new FriendRequestCreateRequest(other.getUserId(), null)))
                .isInstanceOf(NoSuchElementException.class);
    }

    @Test
    void 이미_친구면_409() {
        given(friendshipRepository.existsById(new FriendshipId(me.getUserId(), other.getUserId()))).willReturn(true);

        assertThatThrownBy(() -> service.sendRequest(me.getUserId(),
                new FriendRequestCreateRequest(other.getUserId(), null)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void 이미_보낸_요청이_있으면_409() {
        given(requestRepository.findByRequester_UserIdAndAddressee_UserIdAndStatus(
                me.getUserId(), other.getUserId(), FriendRequestStatus.PENDING))
                .willReturn(Optional.of(request(me, other)));

        assertThatThrownBy(() -> service.sendRequest(me.getUserId(),
                new FriendRequestCreateRequest(other.getUserId(), null)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void 새_요청은_PENDING() {
        FriendRequestCreateResponse created = service.sendRequest(me.getUserId(),
                new FriendRequestCreateRequest(null, "BBBBBBBB"));

        assertThat(created.status()).isEqualTo(FriendRequestStatus.PENDING);
        assertThat(created.requestId()).isNotNull();
    }

    @Test
    void 상대가_먼저_보냈으면_바로_친구가_되고_요청_행은_지운다() {
        FriendRequest reverse = request(other, me);
        given(requestRepository.findByRequester_UserIdAndAddressee_UserIdAndStatus(
                other.getUserId(), me.getUserId(), FriendRequestStatus.PENDING)).willReturn(Optional.of(reverse));

        FriendRequestCreateResponse created = service.sendRequest(me.getUserId(),
                new FriendRequestCreateRequest(other.getUserId(), null));

        assertThat(created.status()).isEqualTo(FriendRequestStatus.ACCEPTED);
        assertThat(created.requestId()).isEqualTo(reverse.getRequestId());
        verify(friendshipRepository, times(2)).save(any(Friendship.class));
        verify(requestRepository).delete(reverse);
        verify(requestRepository, never()).save(any(FriendRequest.class));
    }

    @Test
    void 요청_한도를_넘으면_429() {
        given(rateLimiter.tryAcquire(eq("friend-request"), anyString(), anyInt(), any())).willReturn(false);

        assertThatThrownBy(() -> service.sendRequest(me.getUserId(),
                new FriendRequestCreateRequest(other.getUserId(), null)))
                .isInstanceOf(RateLimitExceededException.class);
    }

    // ── 수락·거절·취소 ─────────────────────────────────

    @Test
    void 받은_사람이_수락하면_양방향_친구가_되고_요청은_지운다() {
        FriendRequest received = request(other, me);
        given(requestRepository.findById(received.getRequestId())).willReturn(Optional.of(received));

        service.accept(me.getUserId(), received.getRequestId());

        verify(friendshipRepository, times(2)).save(any(Friendship.class));
        verify(requestRepository).delete(received);
    }

    @Test
    void 보낸_사람은_수락할_수_없다() {
        FriendRequest sent = request(me, other);
        given(requestRepository.findById(sent.getRequestId())).willReturn(Optional.of(sent));

        assertThatThrownBy(() -> service.accept(me.getUserId(), sent.getRequestId()))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void 이미_거절된_요청을_수락하면_409() {
        FriendRequest received = request(other, me);
        received.reject();
        given(requestRepository.findById(received.getRequestId())).willReturn(Optional.of(received));

        assertThatThrownBy(() -> service.accept(me.getUserId(), received.getRequestId()))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void 받은_사람이_지우면_거절_보낸_사람이_지우면_취소() {
        FriendRequest received = request(other, me);
        FriendRequest sent = request(me, other);
        given(requestRepository.findById(received.getRequestId())).willReturn(Optional.of(received));
        given(requestRepository.findById(sent.getRequestId())).willReturn(Optional.of(sent));

        service.decline(me.getUserId(), received.getRequestId());
        service.decline(me.getUserId(), sent.getRequestId());

        assertThat(received.getStatus()).isEqualTo(FriendRequestStatus.REJECTED);
        assertThat(sent.getStatus()).isEqualTo(FriendRequestStatus.CANCELED);
        assertThat(received.getRespondedAt()).isNotNull();
    }

    @Test
    void 남의_요청은_거절할_수_없다() {
        User third = user("제3자", "CCCCCCCC");
        FriendRequest others = request(other, third);
        given(requestRepository.findById(others.getRequestId())).willReturn(Optional.of(others));

        assertThatThrownBy(() -> service.decline(me.getUserId(), others.getRequestId()))
                .isInstanceOf(AccessDeniedException.class);
    }

    // ── 목록 ─────────────────────────────────────────

    @Test
    void 받은_요청함을_열면_본_시각을_고친다() {
        given(requestRepository.findReceived(eq(me.getUserId()), eq(FriendRequestStatus.PENDING), any()))
                .willReturn(new SliceImpl<>(List.of(request(other, me))));

        var page = service.findRequests(me.getUserId(), "received", 0, 20);

        assertThat(page.items()).singleElement().satisfies(item ->
                assertThat(item.user().userId()).isEqualTo(other.getUserId()));
        verify(userRepository).markFriendRequestsSeen(eq(me.getUserId()), any(Instant.class));
    }

    @Test
    void 보낸_요청함은_본_시각을_고치지_않는다() {
        given(requestRepository.findSent(eq(me.getUserId()), eq(FriendRequestStatus.PENDING), any()))
                .willReturn(new SliceImpl<>(List.of(request(me, other))));

        var page = service.findRequests(me.getUserId(), "sent", 0, 20);

        assertThat(page.items()).singleElement().satisfies(item ->
                assertThat(item.user().userId()).isEqualTo(other.getUserId()));
        verify(userRepository, never()).markFriendRequestsSeen(any(), any());
    }

    @Test
    void 요청함_이름이_틀리면_400() {
        assertThatThrownBy(() -> service.findRequests(me.getUserId(), "all", 0, 20))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 친구_목록의_도장_수는_없으면_0() {
        User third = user("제3자", "CCCCCCCC");
        given(friendshipRepository.findFriends(eq(me.getUserId()), any())).willReturn(new SliceImpl<>(List.of(
                Friendship.builder().user(me).friend(other).build(),
                Friendship.builder().user(me).friend(third).build())));
        List<Object[]> counts = List.<Object[]>of(new Object[]{other.getUserId(), 3L});
        given(passportRepository.countByUserIds(any())).willReturn(counts);

        SliceResponse<FriendItemResponse> friends = service.findFriends(me.getUserId(), 0, 20);

        assertThat(friends.items()).extracting(FriendItemResponse::stampCount).containsExactly(3, 0);
    }

    // ── 픽스처 ─────────────────────────────────────────

    private static User user(String nickname, String friendCode) {
        User user = User.builder().nickname(nickname).email(nickname + "@test.com").password("x").build();
        set(User.class, user, "userId", UUID.randomUUID());
        set(User.class, user, "friendCode", friendCode);
        return user;
    }

    private static FriendRequest request(User from, User to) {
        return withId(FriendRequest.builder().requester(from).addressee(to).build());
    }

    private static FriendRequest withId(FriendRequest request) {
        if (request.getRequestId() == null) {
            set(FriendRequest.class, request, "requestId", UUID.randomUUID());
        }
        return request;
    }

    private static <T> void set(Class<T> type, T target, String field, Object value) {
        try {
            var f = type.getDeclaredField(field);
            f.setAccessible(true);
            f.set(target, value);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
