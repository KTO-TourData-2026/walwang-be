package com.server.walwang_be.controller;

import com.server.walwang_be.service.AlternativeStoreService;
import com.server.walwang_be.dto.CourseStoreResponse;
import com.server.walwang_be.dto.ReviewResponse;
import com.server.walwang_be.dto.StoreCardResponse;
import com.server.walwang_be.dto.StoreDetailResponse;
import com.server.walwang_be.entity.DogSize;
import com.server.walwang_be.service.MapStoreService;
import com.server.walwang_be.service.StoreService;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/stores")
@RequiredArgsConstructor
@Validated
public class StoreController {

    private final StoreService storeService;
    private final AlternativeStoreService alternativeStoreService;
    private final MapStoreService mapStoreService;

    /**
     * 지도 핀 조회. 공사 데이터와 매칭된 가게만 준다 —
     * 반려동물 동반이 확인된 곳이라 지도가 훨씬 읽힌다.
     *
     * 공사 API를 요청마다 호출하며, 실패하면 빈 목록을 준다(지도는 떠야 한다).
     * size를 주면 그 크기로 동반 불가인 곳을 뺀다.
     */
    @GetMapping
    public ResponseEntity<List<StoreCardResponse>> findNearby(
            @RequestParam double lat,
            @RequestParam double lng,
            @RequestParam(defaultValue = "2000") @Min(1) @Max(5000) int radius,
            @RequestParam(required = false) DogSize size,
            @RequestParam(defaultValue = "false") boolean demo,
            @RequestParam(defaultValue = "" + MapStoreService.DEFAULT_LIMIT)
            @Min(1) @Max(MapStoreService.MAX_LIMIT) int limit) {
        return ResponseEntity.ok(mapStoreService.findVerifiedNearby(lat, lng, radius, size, demo, limit));
    }

    /**
     * 가게명 부분 일치 검색. 최대 50건.
     *
     * lat·lng 를 함께 주면 가까운 순, 안 주면 이름순이다. 하나만 주면 400 —
     * 반쪽 좌표로 엉뚱한 순서를 내보내는 것보다 앱이 바로 알아차리는 편이 낫다.
     * 좌표는 정렬에만 쓰고 저장하지 않는다(처리방침 "위치정보 수집하지 않음").
     */
    @GetMapping("/search")
    public ResponseEntity<List<StoreCardResponse>> search(
            @RequestParam @NotBlank String keyword,
            @RequestParam(required = false) @DecimalMin("-90") @DecimalMax("90") Double lat,
            @RequestParam(required = false) @DecimalMin("-180") @DecimalMax("180") Double lng,
            @RequestParam(defaultValue = "false") boolean demo) {
        if ((lat == null) != (lng == null)) {
            throw new IllegalArgumentException("lat 과 lng 는 함께 보내야 합니다.");
        }
        if (lat == null) {
            return ResponseEntity.ok(storeService.search(keyword, demo));
        }
        return ResponseEntity.ok(storeService.searchNearest(keyword, lat, lng, demo));
    }

    /**
     * 가게 상세. 리뷰 본문은 빠지고 썸네일과 태그만 포함된다.
     * 인증을 거치지 않은 리뷰의 썸네일은 작성자 본인에게만 나간다.
     */
    @GetMapping("/{storeId}")
    public ResponseEntity<StoreDetailResponse> findDetail(
            @AuthenticationPrincipal UUID userId,
            @PathVariable UUID storeId,
            @RequestParam(defaultValue = "false") boolean demo) {
        return ResponseEntity.ok(storeService.findDetail(storeId, demo, userId));
    }

    /**
     * 가게의 리뷰 목록. 최신순. 실제 리뷰와 시연 리뷰가 함께 나간다.
     *
     * demo는 받기만 하고 쓰지 않는다. 배포된 앱이 계속 붙여 보내므로 파라미터를 빼면
     * 요청이 깨질 수 있어 남겨 둔다. 앱이 더 이상 보내지 않게 되면 지워도 된다.
     */
    @GetMapping("/{storeId}/reviews")
    public ResponseEntity<List<ReviewResponse>> findReviews(
            @AuthenticationPrincipal UUID userId,
            @PathVariable UUID storeId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @RequestParam(defaultValue = "false") boolean demo) {
        return ResponseEntity.ok(storeService.findReviews(storeId, page, size, userId));
    }

    /** 가게 저장. 이미 저장돼 있어도 200. demo가 정한 쪽에 담긴다. */
    @PostMapping("/{storeId}/save")
    public ResponseEntity<Void> saveStore(@AuthenticationPrincipal UUID userId,
                                          @PathVariable UUID storeId,
                                          @RequestParam(defaultValue = "false") boolean demo) {
        storeService.saveStore(userId, storeId, demo);
        return ResponseEntity.ok().build();
    }

    /** 저장 해제. 저장돼 있지 않아도 200. demo가 정한 쪽에서만 빠진다. */
    @DeleteMapping("/{storeId}/save")
    public ResponseEntity<Void> unsaveStore(@AuthenticationPrincipal UUID userId,
                                            @PathVariable UUID storeId,
                                            @RequestParam(defaultValue = "false") boolean demo) {
        storeService.unsaveStore(userId, storeId, demo);
        return ResponseEntity.ok().build();
    }
    /**
     * 거절당했을 때의 대안. 기준 가게 반경 500m 안, 같은 업종, 가까운 순 최대 3곳.
     *
     * 코스 추천과 같은 근거 기준을 쓴다 — 공사 확인이나 리뷰 확인 중 하나는 있어야 하고,
     * 해당 크기로 동반 불가인 곳은 뺀다. 조건에 맞는 곳이 없으면 빈 배열이다.
     */
    @GetMapping("/{storeId}/alternatives")
    public ResponseEntity<List<CourseStoreResponse>> findAlternatives(
            @PathVariable UUID storeId,
            @RequestParam DogSize size,
            @RequestParam(defaultValue = "false") boolean demo) {
        return ResponseEntity.ok(alternativeStoreService.findAlternatives(storeId, size, demo));
    }
}
