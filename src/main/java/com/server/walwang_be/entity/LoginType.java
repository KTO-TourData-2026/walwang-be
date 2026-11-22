package com.server.walwang_be.entity;

/**
 * 가입 방식. GET /user/me 의 loginType.
 *
 * 카카오를 연동한 이메일 회원도 EMAIL 이다 — 연동 여부는 kakaoLinked 로 따로 나간다.
 * 앱은 이 값으로 비밀번호 변경 메뉴와 카카오 연동 해제 버튼을 보일지 정한다.
 */
public enum LoginType {
    /** 이메일·비밀번호로 가입한 회원 (2026-12-21까지 가입). */
    EMAIL,
    /** 카카오로만 가입한 회원. 비밀번호가 없다. */
    KAKAO
}
