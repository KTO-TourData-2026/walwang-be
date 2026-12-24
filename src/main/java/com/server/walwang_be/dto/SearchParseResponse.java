package com.server.walwang_be.dto;

import java.util.List;

/** POST /search/parse 응답 — { "tags": [ { "code", "name" } ] } (명세서 그대로). */
public record SearchParseResponse(List<Tag> tags) {

    public record Tag(String code, String name) {
    }
}
