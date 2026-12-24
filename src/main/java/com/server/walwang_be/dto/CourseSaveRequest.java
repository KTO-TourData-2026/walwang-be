package com.server.walwang_be.dto;

import com.server.walwang_be.entity.CourseDuration;
import com.server.walwang_be.entity.CoursePurpose;
import com.server.walwang_be.entity.DogSize;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

/**
 * 코스 저장 요청.
 *
 * 거리·시간·경로는 받지 않는다. 티맵에서 얻은 값이라 24시간을 넘겨 보관할 수 없어
 * 저장하지 않고, 조회할 때마다 다시 계산해 내려준다.
 *
 * 출발 좌표는 받지도 저장하지도 않는다(처리방침 "지도 화면 좌표 저장 안 함"). 가게에서 출발한 코스만
 * startStoreId 로 출발 가게를 남기고, 지도 중심에서 출발한 코스는 조회 때 첫 가게부터 보여준다(KAN-49).
 *
 * storeIds 는 추천 결과와 달라도 된다 — 이용자가 뺀 가게를 제외하고 보낸다(1~5곳).
 */
public record CourseSaveRequest(
        @NotBlank @Size(max = 100) String title,
        @NotNull DogSize dogSize,
        @NotEmpty List<CoursePurpose> purposes,
        @NotNull CourseDuration duration,
        @Size(max = 500) String description,
        /** 순서가 곧 arrivalOrder다. 출발점의 nil UUID가 섞여 오면 건너뛴다. */
        @NotEmpty List<UUID> storeIds,
        /** 출발 가게. 지도 중심에서 출발한 코스면 비운다. */
        UUID startStoreId
) {
}
