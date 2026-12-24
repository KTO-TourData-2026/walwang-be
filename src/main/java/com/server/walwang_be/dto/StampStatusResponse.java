package com.server.walwang_be.dto;

import com.server.walwang_be.entity.Passport;
import com.server.walwang_be.entity.StampStatus;

import java.util.UUID;

/** GET /user/me/passport/{id}/stamp — 도장 생성 상태 폴링 (KAN-45). */
public record StampStatusResponse(UUID id, StampStatus status, String stampUrl) {

    public static StampStatusResponse from(Passport passport) {
        return new StampStatusResponse(passport.getPassportId(), passport.getStatus(),
                PassportSummaryResponse.stampUrlOf(passport));
    }
}
