package com.server.walwang_be.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.UUID;

/**
 * 여권 도장. 동반 가능한 가게에 다녀왔다는 기록이다.
 *
 * 리뷰 하나당 최대 한 장이라 review_id에 unique를 건다 —
 * 재시도가 겹쳐도 도장이 두 장 찍히지 않는다.
 *
 * 리뷰가 지워지면 도장도 함께 사라진다. 다녀온 증거가 없어졌기 때문이다.
 */
@Entity
@Table(name = "passports")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Passport {

    public static final int DIARY_MAX_LENGTH = 200;

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "passport_id")
    private UUID passportId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "review_id", nullable = false, unique = true)
    private Review review;

    /** 리뷰를 따라가면 알 수 있지만, 목록에서 가게명을 붙일 때 조인을 하나 줄여준다. */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "store_id", nullable = false)
    private Store store;

    /** 실루엣 도장 URL. 아직 만들어지지 않았으면 비어 있다. */
    @Column(name = "stamp_url", length = 500)
    private String stampUrl;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private StampStatus status;

    /**
     * 시연 중에 찍힌 도장인지. 리뷰의 is_demo를 그대로 물려받는다.
     * 조회는 항상 이 값으로 갈라진다 — 시연 모드를 끄면 시연 도장은 보이지 않아야 한다.
     */
    @Column(name = "is_demo", nullable = false)
    private boolean demo;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    /**
     * 도장 하나당 짧은 일기(200자). 따로 비공개로 둘 수 없다 — 프로필 공개 범위에 따라
     * 도장과 함께 보인다. 쓰지 않았으면 비어 있다. 여권 행과 함께 지워진다.
     */
    @Column(name = "diary", length = DIARY_MAX_LENGTH)
    private String diary;

    /** 일기를 마지막으로 쓰거나 고친 시각. 일기가 없으면 비어 있다. */
    @Column(name = "diary_updated_at")
    private Instant diaryUpdatedAt;

    @Builder
    private Passport(User user, Review review, Store store, StampStatus status,
                     String stampUrl, boolean demo) {
        this.user = user;
        this.review = review;
        this.store = store;
        this.status = status;
        this.stampUrl = stampUrl;
        this.demo = demo;
        this.createdAt = Instant.now();
    }

    /** 세그멘테이션이 성공해 실루엣 도장이 생겼다. */
    public void applyStamp(String stampUrl) {
        this.stampUrl = stampUrl;
        this.status = StampStatus.READY;
    }

    /** 실루엣을 따지 못했다. 기본 발도장으로 확정한다. */
    public void applyFallback(String defaultStampUrl) {
        this.stampUrl = defaultStampUrl;
        this.status = StampStatus.FALLBACK;
    }

    /** 일기를 쓰거나 고친다. 길이·빈 값 검증은 요청 DTO 에서 한다. */
    public void writeDiary(String diary) {
        this.diary = diary;
        this.diaryUpdatedAt = Instant.now();
    }

    /** 일기를 지운다. 수정 시각도 함께 비운다 — 남겨두면 "일기를 쓴 적 있음"이 드러난다. */
    public void deleteDiary() {
        this.diary = null;
        this.diaryUpdatedAt = null;
    }

    public boolean hasDiary() {
        return diary != null;
    }
}
