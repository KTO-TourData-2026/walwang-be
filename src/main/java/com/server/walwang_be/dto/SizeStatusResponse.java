package com.server.walwang_be.dto;

import com.server.walwang_be.entity.AvailabilityStatus;
import com.server.walwang_be.entity.DogSize;
import com.server.walwang_be.entity.StoreSizeStatus;

/**
 * 반려견 크기별 동반 가능 상태.
 * status는 저장된 값이 아니라 score로 매번 계산된 결과다.
 */
public record SizeStatusResponse(
        DogSize size,
        AvailabilityStatus status,
        int possibleCount,
        int impossibleCount
) {
    /** 행이 아직 없는 크기 (KAN-83). 건수 0 이라 UNKNOWN 이다 — 시드 SQL 로 만든 행과 같은 값이다. */
    public static SizeStatusResponse unknown(DogSize size) {
        return new SizeStatusResponse(size, AvailabilityStatus.UNKNOWN, 0, 0);
    }

    /**
     * 크기별 상태를 DogSize 순서로, 빠진 크기는 UNKNOWN 으로 채운다.
     * 행이 없는 가게가 빈 배열로 나가면 화면이 아무것도 못 그린다 (seed-store-size-status.sql 주석).
     *
     * @param only null 이면 모든 크기, 아니면 그 크기만
     */
    public static java.util.List<SizeStatusResponse> fill(java.util.Collection<StoreSizeStatus> rows, DogSize only) {
        java.util.Map<DogSize, StoreSizeStatus> bySize = new java.util.EnumMap<>(DogSize.class);
        rows.forEach(row -> bySize.put(row.getSize(), row));
        java.util.List<SizeStatusResponse> result = new java.util.ArrayList<>();
        for (DogSize size : DogSize.values()) {
            if (only != null && size != only) {
                continue;
            }
            StoreSizeStatus row = bySize.get(size);
            result.add(row == null ? unknown(size) : from(row));
        }
        return result;
    }

    public static SizeStatusResponse from(StoreSizeStatus entity) {
        return new SizeStatusResponse(
                entity.getSize(),
                entity.status(),
                entity.getPossibleCount(),
                entity.getImpossibleCount());
    }
}
