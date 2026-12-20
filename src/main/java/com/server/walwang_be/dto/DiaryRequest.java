package com.server.walwang_be.dto;

import com.server.walwang_be.entity.Passport;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** PUT /user/me/passport/{id}/diary. 비우려면 DELETE 를 쓴다. 처리방침 "일기 내용(200자 이내)". */
public record DiaryRequest(@NotBlank @Size(max = Passport.DIARY_MAX_LENGTH) String content) {
}
