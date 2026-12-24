package com.server.walwang_be.entity;

/**
 * 나와 상대의 관계. 친구 코드 조회·작성자 프로필에서 버튼 상태를 정하는 데 쓴다.
 *
 * 차단은 여기 없다 — 차단 관계면 상대가 아예 404 로 보인다.
 */
public enum FriendRelation {
    /** 나 자신. */
    ME,
    /** 친구. */
    FRIEND,
    /** 내가 보낸 요청이 대기 중. */
    REQUESTED,
    /** 상대가 보낸 요청이 대기 중. */
    RECEIVED,
    /** 아무 관계 없음. */
    NONE
}
