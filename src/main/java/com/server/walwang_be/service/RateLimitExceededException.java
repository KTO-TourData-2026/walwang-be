package com.server.walwang_be.service;

/** 회원별 요청 한도를 넘었다 → 429 (GlobalExceptionHandler). */
public class RateLimitExceededException extends RuntimeException {

    public RateLimitExceededException(String message) {
        super(message);
    }
}
