package com.server.walwang_be.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;

/** POST /user/password-reset/send */
public record PasswordResetSendRequest(
        @NotBlank @Email String email
) {
}
