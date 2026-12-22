package com.server.walwang_be.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * 외부 공공데이터로 확인한 가게의 반려동물 동반 정보 (KAN-89).
 *
 * 공사 API 처럼 요청마다 묻지 않고 파일 데이터를 미리 적재해 둔다. 지금은 한국문화정보원
 * "전국 반려동물 동반 가능 문화시설 위치 데이터"(이용허락 제한 없음)만 들어온다.
 * 가게 이름과 좌표(150m 이내)로 맞춘 결과를 db/load-store-pet-info.sql 로 넣는다.
 *
 * 행이 있으면 상세의 petVerified=true, petInfoSource=source 가 된다.
 * 크기·제한사항 같은 세부 값은 응답에 내보낼 필드가 아직 없어 저장만 해 둔다 —
 * 내보내려면 상세 응답 형태가 바뀌므로 명세 변경을 거쳐야 한다.
 *
 * 가게가 지워지면 함께 지워진다(FK ON DELETE CASCADE, SQL 에서 정의).
 */
@Entity
@Table(name = "store_pet_info")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class StorePetInfo {

    @Id
    @Column(name = "store_id")
    private UUID storeId;

    /** 앱에 표기할 출처 이름. 예: "한국문화정보원". */
    @Column(nullable = false, length = 50)
    private String source;

    /** 출처 데이터에 적힌 시설명. 매칭 확인용. */
    @Column(name = "source_name", length = 200)
    private String sourceName;

    /** 입장 가능 동물 크기 원문. 예: "모두 가능", "5kg 미만 소형". */
    @Column(name = "allowed_size", length = 100)
    private String allowedSize;

    /** 반려동물 제한사항 원문. */
    @Column(length = 300)
    private String restriction;

    private Boolean indoor;

    private Boolean outdoor;

    @Column(name = "extra_fee", length = 300)
    private String extraFee;

    /** 출처 데이터의 최종작성일. */
    @Column(name = "source_updated_at")
    private LocalDate sourceUpdatedAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
}
