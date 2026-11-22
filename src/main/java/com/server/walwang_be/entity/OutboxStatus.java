package com.server.walwang_be.entity;

/** outbox 행의 전송 상태. */
public enum OutboxStatus {

    /** 아직 큐에 보내지 않았다. 릴레이가 이 상태만 집어 간다. */
    PENDING,
    /** 큐에 보냈다. sent_at 이 채워진다. */
    SENT,
    /** 보내기를 포기했다. 사람이 보고 판단한다. */
    FAILED
}
