package com.server.walwang_be.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** POST /search/parse 요청 (KAN-50). */
public record SearchParseRequest(@NotBlank @Size(max = 100) String query) {
}
