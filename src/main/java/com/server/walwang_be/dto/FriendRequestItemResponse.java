package com.server.walwang_be.dto;

import com.server.walwang_be.entity.FriendRequest;
import com.server.walwang_be.entity.User;

import java.time.Instant;
import java.util.UUID;

/** GET /friends/requests 의 한 줄. user 는 받은 요청함이면 보낸 사람, 보낸 요청함이면 받은 사람이다. */
public record FriendRequestItemResponse(UUID requestId, UserSummaryResponse user, Instant createdAt) {

    public static FriendRequestItemResponse of(FriendRequest request, User counterpart) {
        return new FriendRequestItemResponse(request.getRequestId(), UserSummaryResponse.of(counterpart),
                request.getCreatedAt());
    }
}
