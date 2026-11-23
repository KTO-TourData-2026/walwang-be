package com.server.walwang_be.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * POST /user/password-reset/confirm. 코드 확인과 비밀번호 변경을 한 번에 한다.
 * 새 비밀번호 규칙은 가입과 같다(8~64자).
 */
public record PasswordResetConfirmRequest(
        @NotBlank @Email String email,
        @NotBlank @Pattern(regexp = "\\d{6}") String code,
        @NotBlank @Size(min = 8, max = 64) String newPassword
) {
}
