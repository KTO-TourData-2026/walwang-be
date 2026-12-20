package com.server.walwang_be.dto;

import com.server.walwang_be.entity.CourseDuration;
import com.server.walwang_be.entity.CoursePurpose;
import com.server.walwang_be.entity.DogSize;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.util.List;
import java.util.UUID;

/**
 * POST /courses/compose (KAN-49). 추천 결과에서 가게를 뺀 뒤 경로·거리를 다시 계산한다. 저장하지 않는다.
 *
 * 출발점은 startStoreId 가 있으면 그 가게, 없으면 lat·lng(지도 중심), 둘 다 없으면 첫 가게다.
 * storeIds 는 2~5곳, 순서가 방문 순서다. 출발점의 nil UUID 가 섞여 오면 건너뛴다.
 */
public record CourseComposeRequest(
        @NotNull DogSize dogSize,
        @NotNull CourseDuration duration,
        /** 응답에 그대로 돌려준다. 없으면 빈 목록. */
        List<CoursePurpose> purposes,
        UUID startStoreId,
        Double lat,
        Double lng,
        @NotEmpty List<UUID> storeIds
) {
    public static final int MIN_STORES = 2;
    public static final int MAX_STORES = 5;
}
