package com.server.walwang_be.controller;

import com.server.walwang_be.dto.FriendCodeLookupResponse;
import com.server.walwang_be.dto.FriendItemResponse;
import com.server.walwang_be.dto.FriendRequestCreateRequest;
import com.server.walwang_be.dto.FriendRequestCreateResponse;
import com.server.walwang_be.dto.FriendRequestItemResponse;
import com.server.walwang_be.dto.SliceResponse;
import com.server.walwang_be.service.FriendService;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import com.server.walwang_be.service.IdempotencyService;
import org.springframework.web.bind.annotation.RequestHeader;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** 친구 (KAN-43). 전부 로그인 필요. */
@RestController
@RequiredArgsConstructor
@Validated
public class FriendController {

    private final FriendService friendService;
    private final IdempotencyService idempotencyService;

    /** 친구 코드로 회원 찾기. 404 없음·차단 / 429 */
    @GetMapping("/users/by-friend-code/{friendCode}")
    public ResponseEntity<FriendCodeLookupResponse> findByFriendCode(
            @AuthenticationPrincipal UUID userId, @PathVariable String friendCode) {
        return ResponseEntity.ok(friendService.findByFriendCode(userId, friendCode));
    }

    /** 친구 요청. 상대 요청이 이미 있으면 바로 수락(ACCEPTED). 201 / 400 / 404 / 409 / 429 */
    @PostMapping("/friends/requests")
    public ResponseEntity<FriendRequestCreateResponse> sendRequest(
            @AuthenticationPrincipal UUID userId, @RequestBody FriendRequestCreateRequest request,
            @RequestHeader(value = IdempotencyService.HEADER, required = false) String idempotencyKey) {
        return idempotencyService.execute(userId, "friend-request", idempotencyKey, FriendRequestCreateResponse.class,
                () -> ResponseEntity.status(HttpStatus.CREATED).body(friendService.sendRequest(userId, request)));
    }

    /** 대기 중인 친구 요청 목록. box=received 를 열면 hasUnreadFriendRequest 가 false 가 된다. */
    @GetMapping("/friends/requests")
    public ResponseEntity<SliceResponse<FriendRequestItemResponse>> findRequests(
            @AuthenticationPrincipal UUID userId,
            @RequestParam(defaultValue = "received") String box,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(50) int size) {
        return ResponseEntity.ok(friendService.findRequests(userId, box, page, size));
    }

    /** 받은 요청 수락. 403 / 404 / 409 */
    @PostMapping("/friends/requests/{requestId}/accept")
    public ResponseEntity<Void> accept(@AuthenticationPrincipal UUID userId, @PathVariable UUID requestId) {
        friendService.accept(userId, requestId);
        return ResponseEntity.ok().build();
    }

    /** 받은 요청 거절 / 보낸 요청 취소. 403 / 404 / 409 */
    @DeleteMapping("/friends/requests/{requestId}")
    public ResponseEntity<Void> decline(@AuthenticationPrincipal UUID userId, @PathVariable UUID requestId) {
        friendService.decline(userId, requestId);
        return ResponseEntity.ok().build();
    }

    /** 친구 목록. 최근에 친구가 된 순. */
    @GetMapping("/friends")
    public ResponseEntity<SliceResponse<FriendItemResponse>> findFriends(
            @AuthenticationPrincipal UUID userId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(50) int size) {
        return ResponseEntity.ok(friendService.findFriends(userId, page, size));
    }

    /** 친구 끊기. 친구가 아니어도 200. */
    @DeleteMapping("/friends/{friendId}")
    public ResponseEntity<Void> unfriend(@AuthenticationPrincipal UUID userId, @PathVariable UUID friendId) {
        friendService.unfriend(userId, friendId);
        return ResponseEntity.ok().build();
    }
}
