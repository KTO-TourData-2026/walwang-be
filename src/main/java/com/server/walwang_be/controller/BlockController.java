package com.server.walwang_be.controller;

import com.server.walwang_be.dto.BlockItemResponse;
import com.server.walwang_be.dto.SliceResponse;
import com.server.walwang_be.service.BlockService;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** 차단 (KAN-44). 전부 로그인 필요. */
@RestController
@RequiredArgsConstructor
@Validated
public class BlockController {

    private final BlockService blockService;

    /** 차단. 친구 관계·요청을 함께 지운다. 200 / 400 자기 자신 / 404 */
    @PostMapping("/users/{userId}/block")
    public ResponseEntity<Void> block(@AuthenticationPrincipal UUID me, @PathVariable UUID userId) {
        blockService.block(me, userId);
        return ResponseEntity.ok().build();
    }

    /** 차단 해제. 200 */
    @DeleteMapping("/users/{userId}/block")
    public ResponseEntity<Void> unblock(@AuthenticationPrincipal UUID me, @PathVariable UUID userId) {
        blockService.unblock(me, userId);
        return ResponseEntity.ok().build();
    }

    /** 내가 차단한 목록. */
    @GetMapping("/user/me/blocks")
    public ResponseEntity<SliceResponse<BlockItemResponse>> findBlocks(
            @AuthenticationPrincipal UUID me,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(50) int size) {
        return ResponseEntity.ok(blockService.findBlocks(me, page, size));
    }
}
