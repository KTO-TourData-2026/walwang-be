package com.server.walwang_be.entity;

/** outbox 에 쌓이는 작업 종류. 지금은 도장 생성뿐이다. */
public enum OutboxEventType {
    /** 리뷰 사진으로 실루엣 도장을 만든다. aggregate_id = passport_id. */
    STAMP
}
