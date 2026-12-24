package com.server.walwang_be.dto;

import com.server.walwang_be.entity.FriendRequestStatus;

import java.util.UUID;

/**
 * POST /friends/requests.
 * 상대가 먼저 보낸 요청이 있었으면 새로 만들지 않고 그 요청을 수락한다 — status=ACCEPTED,
 * requestId 는 상대가 보냈던 요청의 ID 다.
 */
public record FriendRequestCreateResponse(UUID requestId, FriendRequestStatus status) {
}
