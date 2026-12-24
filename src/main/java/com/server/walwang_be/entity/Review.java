package com.server.walwang_be.entity;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.Collection;
import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;

/**
 * 가게 방문 리뷰. 이 리뷰들이 쌓여 store_size_status의 점수가 된다.
 *
 * 태그에는 개수가 붙지 않으므로 별도 엔티티 대신 @ElementCollection으로 둔다 —
 * 리뷰가 지워지면 태그도 함께 사라져야 하는데, 이 매핑이 그걸 보장한다.
 */
@Entity
@Table(name = "reviews")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Review {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "review_id")
    private UUID reviewId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "store_id", nullable = false)
    private Store store;

    /** 이 크기의 개가 동반 가능했는지. 점수 계산의 방향을 정한다. */
    @Column(name = "dog_allowed", nullable = false)
    private boolean dogAllowed;

    @Enumerated(EnumType.STRING)
    @Column(name = "dog_size", nullable = false, length = 20)
    private DogSize dogSize;

    /**
     * 사진은 선택이다 — 거절당한 리뷰는 찍을 사진 자체가 없다.
     * photoUrl은 EXIF를 지운 원본, thumbnailUrl은 목록용으로 줄인 사본이며 둘은 항상 함께 존재한다.
     */
    @Column(name = "photo_url", length = 500)
    private String photoUrl;

    @Column(name = "thumbnail_url", length = 500)
    private String thumbnailUrl;

    @Column(length = 1000)
    private String content;

    @ElementCollection(fetch = FetchType.LAZY)
    @CollectionTable(name = "review_tags", joinColumns = @JoinColumn(name = "review_id"))
    @Enumerated(EnumType.STRING)
    @Column(name = "tag", nullable = false, length = 30)
    private Set<StoreTag> tags = EnumSet.noneOf(StoreTag.class);

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    /**
     * 시연용으로 심어둔 리뷰인지.
     * 조회는 항상 이 값으로 갈라진다 — 시연 모드는 목 리뷰만, 평소에는 실제 리뷰만 본다.
     */
    @Column(name = "is_demo", nullable = false)
    private boolean demo;

    /**
     * 영수증 인증을 거친 리뷰인지.
     *
     * 시연 모드는 OCR을 건너뛰므로 가보지 않은 가게에도 리뷰를 쓸 수 있다.
     * 그렇게 들어온 리뷰는 실제 데이터에 섞이면 안 된다 — 읽는 쪽은 blind_status와
     * 같은 자리에서 이 값을 존중해야 한다. 남에게는 보이지 않고, 집계에도 들어가지 않는다.
     *
     * is_demo와는 축이 다르다. AI팀이 넣은 목 리뷰는 시연용이지만 verified=true라
     * 시연 모드에서 모두에게 보인다.
     */
    @Column(name = "verified", nullable = false)
    private boolean verified;

    /**
     * 노출 상태. 신고가 들어와도 서버는 스스로 바꾸지 않는다 —
     * 관리자가 내용을 보고 관리자 페이지에서 정한다(blind/unblind).
     * 읽는 쪽은 이 값을 존중해야 한다 — 가려둔 리뷰가 집계에 남으면 가린 의미가 없다.
     */
    @Enumerated(EnumType.STRING)
    @Column(name = "blind_status", nullable = false, length = 20)
    private BlindStatus blindStatus;

    /**
     * 보류 사유 (KAN-79). ReviewHoldRules.Reason 이름을 쉼표로 이어 담는다. 보류된 적이 없으면 비어 있다.
     * 승인·블라인드 뒤에도 지우지 않는다 — 왜 보류됐었는지 나중에 확인할 수 있어야 한다.
     */
    @Column(name = "hold_reason", length = 100)
    private String holdReason;

    /** 가린 시각. 정상 상태면 비어 있다. 이의제기 기한을 세는 기준이 된다. */
    @Column(name = "blinded_at")
    private Instant blindedAt;

    @Builder
    private Review(User user, Store store, boolean dogAllowed, DogSize dogSize,
                   String photoUrl, String thumbnailUrl, String content,
                   Collection<StoreTag> tags, boolean demo, boolean verified) {
        this.user = user;
        this.store = store;
        this.dogAllowed = dogAllowed;
        this.dogSize = dogSize;
        this.photoUrl = photoUrl;
        this.thumbnailUrl = thumbnailUrl;
        this.content = content;
        this.tags = (tags == null || tags.isEmpty())
                ? EnumSet.noneOf(StoreTag.class)
                : EnumSet.copyOf(tags);
        this.createdAt = Instant.now();
        this.demo = demo;
        this.verified = verified;
        this.blindStatus = BlindStatus.NORMAL;
    }

    /**
     * 임시조치. 노출을 끊고 가린 시각을 남긴다(약관 11조, 정보통신망법 44조의2).
     *
     * 이미 가려진 리뷰에는 다시 걸지 않는다 — blindedAt 이 밀리면 30일 기한이 그만큼 늘어난다.
     * 부르는 쪽이 상태를 먼저 확인하고, 여기서도 한 번 더 막는다.
     */
    public void blind() {
        if (blindStatus == BlindStatus.BLINDED) {
            throw new IllegalStateException("이미 블라인드된 리뷰입니다.");
        }
        this.blindStatus = BlindStatus.BLINDED;
        this.blindedAt = Instant.now();
    }

    /**
     * 의심 리뷰 보류 (KAN-79). 등록하는 순간에만 건다 — 이미 노출된 리뷰를 나중에 보류하지 않는다.
     */
    public void hold(String reason) {
        if (blindStatus != BlindStatus.NORMAL) {
            throw new IllegalStateException("정상 상태의 리뷰만 보류할 수 있습니다.");
        }
        this.blindStatus = BlindStatus.HELD;
        this.holdReason = reason;
    }

    /** 보류 승인. 다른 사람에게 보이고 집계에 들어간다. 보류 사유는 기록으로 남겨 둔다. */
    public void approveHold() {
        if (blindStatus != BlindStatus.HELD) {
            throw new IllegalStateException("보류된 리뷰가 아닙니다.");
        }
        this.blindStatus = BlindStatus.NORMAL;
    }

    /** 임시조치 해제. 가린 시각도 지운다 — 지금 가려져 있지 않으므로 셀 기한이 없다. */
    public void unblind() {
        if (blindStatus != BlindStatus.BLINDED) {
            throw new IllegalStateException("블라인드 상태가 아닌 리뷰입니다.");
        }
        this.blindStatus = BlindStatus.NORMAL;
        this.blindedAt = null;
    }
}
