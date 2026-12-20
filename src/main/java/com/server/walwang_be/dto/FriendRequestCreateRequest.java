package com.server.walwang_be.dto;

import java.util.UUID;

/**
 * POST /friends/requests. targetUserId 와 friendCode 중 정확히 하나를 보낸다.
 * 프로필(리뷰·댓글 작성자)에서 보내면 targetUserId, 친구 코드 화면에서 보내면 friendCode.
 */
public record FriendRequestCreateRequest(UUID targetUserId, String friendCode) {
}
