package com.server.walwang_be.controller;

import com.server.walwang_be.dto.CommentCreateRequest;
import com.server.walwang_be.dto.CommentCreateResponse;
import com.server.walwang_be.dto.CommentItemResponse;
import com.server.walwang_be.dto.CommentReportRequest;
import com.server.walwang_be.dto.LikeResponse;
import com.server.walwang_be.dto.SliceResponse;
import com.server.walwang_be.service.PassportCommentService;
import jakarta.validation.Valid;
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

/** 도장 댓글·좋아요·댓글 신고 (KAN-46). 그 도장을 볼 수 있는 사람만. */
@RestController
@RequiredArgsConstructor
@Validated
public class PassportCommentController {

    private final PassportCommentService commentService;
    private final IdempotencyService idempotencyService;

    @GetMapping("/passports/{passportId}/comments")
    public ResponseEntity<SliceResponse<CommentItemResponse>> findComments(
            @AuthenticationPrincipal UUID me,
            @PathVariable UUID passportId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(50) int size) {
        return ResponseEntity.ok(commentService.findComments(me, passportId, page, size));
    }

    /** 201 / 400 50자 초과·빈 글 / 403 / 404 / 429 1분 5건 */
    @PostMapping("/passports/{passportId}/comments")
    public ResponseEntity<CommentCreateResponse> createComment(@AuthenticationPrincipal UUID me,
                                                               @PathVariable UUID passportId,
                                                               @Valid @RequestBody CommentCreateRequest request,
                                                               @RequestHeader(value = IdempotencyService.HEADER,
                                                                       required = false) String idempotencyKey) {
        return idempotencyService.execute(me, "comment-create", idempotencyKey, CommentCreateResponse.class,
                () -> ResponseEntity.status(HttpStatus.CREATED)
                        .body(commentService.createComment(me, passportId, request.content())));
    }

    /** 작성자·도장 주인만. 200 / 403 / 404 */
    @DeleteMapping("/comments/{commentId}")
    public ResponseEntity<Void> deleteComment(@AuthenticationPrincipal UUID me, @PathVariable UUID commentId) {
        commentService.deleteComment(me, commentId);
        return ResponseEntity.ok().build();
    }

    /** 201 / 400 내 댓글 / 404 / 409 이미 신고 / 429 */
    @PostMapping("/comments/{commentId}/reports")
    public ResponseEntity<Void> reportComment(@AuthenticationPrincipal UUID me,
                                              @PathVariable UUID commentId,
                                              @Valid @RequestBody CommentReportRequest request) {
        commentService.reportComment(me, commentId, request.reason());
        return ResponseEntity.status(HttpStatus.CREATED).build();
    }

    /** 좋아요. 멱등. */
    @PostMapping("/passports/{passportId}/likes")
    public ResponseEntity<LikeResponse> like(@AuthenticationPrincipal UUID me, @PathVariable UUID passportId) {
        return ResponseEntity.ok(commentService.like(me, passportId));
    }

    /** 좋아요 취소. 멱등. */
    @DeleteMapping("/passports/{passportId}/likes")
    public ResponseEntity<LikeResponse> unlike(@AuthenticationPrincipal UUID me, @PathVariable UUID passportId) {
        return ResponseEntity.ok(commentService.unlike(me, passportId));
    }
}
