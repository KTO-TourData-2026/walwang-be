package com.server.walwang_be.controller;

import com.server.walwang_be.dto.CourseComposeRequest;
import com.server.walwang_be.dto.CourseCreateResponse;
import com.server.walwang_be.dto.CourseRecommendRequest;
import com.server.walwang_be.dto.CourseResponse;
import com.server.walwang_be.dto.CourseSaveRequest;
import com.server.walwang_be.service.CourseService;
import jakarta.validation.Valid;
import com.server.walwang_be.service.IdempotencyService;
import org.springframework.web.bind.annotation.RequestHeader;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * 클래스 단위 @RequestMapping을 두지 않는다 —
 * 삭제는 예전 경로 /course(단수)를 /courses 와 함께 당분간 연다(KAN-49). 경로를 메서드마다 그대로 적는다.
 */
@RestController
@RequiredArgsConstructor
public class CourseController {

    private final CourseService courseService;
    private final IdempotencyService idempotencyService;

    /**
     * 코스 추천. 저장하지 않고 결과만 돌려준다 —
     * 마음에 들면 클라이언트가 그 값을 그대로 POST /courses 로 보내 저장한다.
     */
    @PostMapping("/courses/recommend")
    public ResponseEntity<CourseResponse> recommend(
            @Valid @RequestBody CourseRecommendRequest request,
            @RequestParam(defaultValue = "false") boolean demo) {
        return ResponseEntity.ok(courseService.recommend(request, demo));
    }

    /** 가게를 뺀 뒤 경로·거리 다시 계산 (KAN-49). 저장하지 않는다. 2~5곳. */
    @PostMapping("/courses/compose")
    public ResponseEntity<CourseResponse> compose(
            @Valid @RequestBody CourseComposeRequest request,
            @RequestParam(defaultValue = "false") boolean demo) {
        return ResponseEntity.ok(courseService.compose(request, demo));
    }

    /** 코스 저장. storeIds의 순서가 곧 방문 순서다. demo가 정한 쪽에 담긴다. */
    @PostMapping("/courses")
    public ResponseEntity<CourseCreateResponse> save(@AuthenticationPrincipal UUID userId,
                                                     @Valid @RequestBody CourseSaveRequest request,
                                                     @RequestParam(defaultValue = "false") boolean demo,
                                                     @RequestHeader(value = IdempotencyService.HEADER, required = false)
                                                     String idempotencyKey) {
        return idempotencyService.execute(userId, "course-save", idempotencyKey, CourseCreateResponse.class,
                () -> ResponseEntity.ok(new CourseCreateResponse(courseService.save(userId, request, demo))));
    }

    /** 저장한 코스 상세. 남의 코스면 403. */
    @GetMapping("/courses/{courseId}")
    public ResponseEntity<CourseResponse> findOne(@AuthenticationPrincipal UUID userId,
                                                  @PathVariable UUID courseId,
                                                  @RequestParam(defaultValue = "false") boolean demo) {
        return ResponseEntity.ok(courseService.findOne(userId, courseId, demo));
    }

    /** 저장한 코스 삭제. 남의 코스면 403. /course(단수)는 구버전 앱용으로 당분간 남긴다. */
    @DeleteMapping({"/courses/{courseId}", "/course/{courseId}"})
    public ResponseEntity<Void> delete(@AuthenticationPrincipal UUID userId,
                                       @PathVariable UUID courseId) {
        courseService.delete(userId, courseId);
        return ResponseEntity.ok().build();
    }
}
