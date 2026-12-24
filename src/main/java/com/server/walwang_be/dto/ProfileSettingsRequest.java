package com.server.walwang_be.dto;

import com.server.walwang_be.entity.ProfileVisibility;
import jakarta.validation.constraints.NotNull;

/**
 * PATCH /user/me/settings.
 * 공개 범위는 여권(도장·원본 사진·일기)과 도장 수에만 적용된다. 앱은 공개로 바꿀 때
 * "도장·사진·일기가 다른 사람에게 보여요"를 안내한다.
 */
public record ProfileSettingsRequest(
        @NotNull ProfileVisibility profileVisibility
) {
}
