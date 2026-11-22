package com.server.walwang_be.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;

import java.time.Instant;

/**
 * 영수증 지문. 같은 영수증으로 리뷰를 여러 번 쓰지 못하게 한다(receipt-verify ALREADY_USED).
 *
 * 지문 = SHA-256(사업자등록번호 + 거래일시 + 승인번호 + 결제 금액). 처리방침에도 이 4개로 적었다.
 * 원문(승인번호, 카드번호 일부 등)은 저장하지 않는다. 영수증 이미지도 저장하지 않고 해시만 둔다.
 *
 * 인증만 하고 리뷰를 쓰지 않으면 저장하지 않는다 — 리뷰 등록 시점에 넣는다.
 *
 * 리뷰가 지워지면(삭제·탈퇴) review_id 만 비우고 지문은 남긴다 — 지우면 같은 영수증으로
 * 다시 쓸 수 있게 된다(ON DELETE SET NULL). 보유 기간은 처리방침 개정에서 정한다.
 */
@Entity
@Table(name = "receipt_fingerprints")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ReceiptFingerprint {

    /** SHA-256 16진수 64자. */
    @Id
    @Column(name = "fingerprint", length = 64)
    private String fingerprint;

    /** 영수증 이미지의 SHA-256. 같은 사진을 다시 올리는지 볼 때 쓴다. */
    @Column(name = "image_hash", length = 64)
    private String imageHash;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "store_id", nullable = false)
    private Store store;

    /** 이 지문으로 쓴 리뷰. 리뷰가 지워지면 비워진다. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "review_id")
    @OnDelete(action = OnDeleteAction.SET_NULL)
    private Review review;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Builder
    private ReceiptFingerprint(String fingerprint, String imageHash, Store store, Review review) {
        this.fingerprint = fingerprint;
        this.imageHash = imageHash;
        this.store = store;
        this.review = review;
        this.createdAt = Instant.now();
    }
}
