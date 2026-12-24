package com.server.walwang_be.service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 의심 리뷰 탐지 규칙 (KAN-78). 걸리면 리뷰를 보류(BlindStatus.HELD)한다.
 *
 * <p><b>거절(동반 불가) 리뷰만 본다.</b> 동반 가능 리뷰는 영수증 인증과 영수증 지문(KAN-52)이 막는다.
 * 거절 리뷰는 영수증 없이 집계되고, 판정이 IMPOSSIBLE 로 바뀌면 가게가 지도·코스에서 빠진다 —
 * 경쟁 가게 깎아내리기에 가장 쓰기 쉬운 자리다.
 *
 * <p><b>판정을 뒤집는 순간만 본다.</b> 같은 날 거절당한 사람들이 각자 리뷰를 쓰는 것은 자연스럽다.
 * 막을 것은 짧은 시간에 거절 리뷰가 몰려 판정이 불가로 뒤집히는 경우뿐이다.
 * 판정 기준(AvailabilityStatus)을 바꾸면 이 규칙도 따라간다 — 같은 함수로 판정한다.
 *
 * <p><b>이미 있는 데이터만 쓴다.</b> 리뷰 작성 시각뿐이다. IP 나 기기 정보처럼 새로 모으는 값은 없다
 * (처리방침 이용 목적 "부정 이용 방지" 범위). 사진 재사용 탐지는 리뷰 사진 해시가 새 수집 항목이라
 * 처리방침 개정 뒤로 미룬다.
 *
 * <p>보류는 집계에서만 빠지고 작성자에게는 평소처럼 보인다. 자동 삭제·자동 불이익은 없다 —
 * 관리자가 승인하면 그대로 집계에 들어간다.
 */
final class ReviewHoldRules {

    /** 판정을 뒤집는 거절 리뷰가 몰렸는지 보는 구간. */
    static final Duration STORE_WINDOW = Duration.ofHours(3);

    /**
     * STORE_WINDOW 안에 이 가게에 들어온 거절 리뷰가 이번 것까지 이 수 이상이면 "몰렸다"고 본다.
     * 하루 1회 제한(KAN-55)이 있어 서로 다른 사람 수와 같다.
     */
    static final long STORE_BURST_COUNT = 3;

    /** 한 사람의 거절 리뷰를 세는 구간. */
    static final Duration USER_WINDOW = Duration.ofHours(24);

    /** 한 사람이 USER_WINDOW 안에 다른 가게들에 거절 리뷰를 이만큼 썼으면, 이번 것이 3곳째라 보류한다. */
    static final long USER_REJECTIONS_BEFORE = 2;

    enum Reason {
        STORE_BURST("3시간 안에 거절 리뷰 3건째로 판정이 불가로 바뀜"),
        USER_BURST("한 계정이 24시간 안에 3곳째 거절 리뷰");

        // 가입 직후 계정 규칙(NEW_ACCOUNT)은 12/22 뺐다. 거절당하고 바로 가입해 쓰는 정상 사용자가 가장 많이 걸리고,
        // 새 계정 하나로는 판정을 뒤집지 못한다. 그 전에 저장된 값은 describe() 가 이름 그대로 보여준다.

        private final String label;

        Reason(String label) {
            this.label = label;
        }

        String label() {
            return label;
        }
    }

    private ReviewHoldRules() {
    }

    /**
     * @param flipsToImpossible       이번 거절 리뷰가 들어가면 이 크기의 판정이 IMPOSSIBLE 로 바뀌는지
     * @param storeRecentOthers       STORE_WINDOW 안에 이 가게에 다른 사람이 쓴 거절 리뷰 수 (이번 리뷰 제외)
     * @param userRecentOtherStores   USER_WINDOW 안에 이 사람이 다른 가게들에 쓴 거절 리뷰 수 (이번 리뷰 제외)
     * @return 걸린 규칙. 비어 있으면 보류하지 않는다
     */
    static List<Reason> evaluate(boolean flipsToImpossible, long storeRecentOthers, long userRecentOtherStores) {
        List<Reason> reasons = new ArrayList<>();
        if (flipsToImpossible && storeRecentOthers + 1 >= STORE_BURST_COUNT) {
            reasons.add(Reason.STORE_BURST);
        }
        if (userRecentOtherStores >= USER_REJECTIONS_BEFORE) {
            reasons.add(Reason.USER_BURST);
        }
        return reasons;
    }

    /** reviews.hold_reason 에 담는 값. 이름을 쉼표로 잇는다(100자 안). */
    static String encode(List<Reason> reasons) {
        return reasons.stream().map(Enum::name).collect(Collectors.joining(","));
    }

    /** 관리자 화면용. 모르는 이름은 그대로 보여준다. */
    static String describe(String encoded) {
        if (encoded == null || encoded.isBlank()) {
            return "";
        }
        List<String> labels = new ArrayList<>();
        for (String name : encoded.split(",")) {
            try {
                labels.add(Reason.valueOf(name.strip()).label());
            } catch (IllegalArgumentException e) {
                labels.add(name.strip());
            }
        }
        return String.join(" / ", labels);
    }
}
