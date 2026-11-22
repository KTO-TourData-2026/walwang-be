package com.server.walwang_be.entity;

/**
 * 친구 요청 상태.
 *
 * 거절·취소된 요청은 바로 지우지 않고 상태만 바꾼다. responded_at 기준 30일이 지나면
 * 청소한다(신규기능 정리 3장, 결정됨).
 */
public enum FriendRequestStatus {

    /** 응답 대기. 같은 두 사람 사이에 하나만 있을 수 있다(부분 unique 인덱스). */
    PENDING,
    /** 수락. friendships 에 양방향 2행이 생긴다. */
    ACCEPTED,
    /** 받은 사람이 거절. */
    REJECTED,
    /** 보낸 사람이 취소. */
    CANCELED
}
