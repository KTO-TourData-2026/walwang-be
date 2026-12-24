package com.server.walwang_be.entity;

/**
 * 프로필 공개 범위. 여권(도장·원본 사진·일기)에만 적용된다. 도장 수는 항상 보인다(12/3 결정).
 *
 * 닉네임·프로필 사진·리뷰 목록은 이 값과 상관없이 보인다 — 리뷰는 가게 화면에서 이미 공개다.
 *
 * 기본값은 PRIVATE다. 기존 회원도 PRIVATE로 시작한다 — 가입할 때 "본인 전용"이라고 안내한
 * 도장을 이용자가 고르지도 않았는데 남에게 열 수는 없다(약관 9조 4항 개정 전 가입자).
 */
public enum ProfileVisibility {

    /** 누구나. */
    PUBLIC,
    /** 친구만. */
    FRIENDS,
    /** 본인만. */
    PRIVATE
}
