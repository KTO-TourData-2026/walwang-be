package com.server.walwang_be.controller;

import com.server.walwang_be.dto.SearchParseRequest;
import com.server.walwang_be.dto.SearchParseResponse;
import com.server.walwang_be.service.SearchService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** 자연어 검색 (KAN-50). 로그인 필요. */
@RestController
@RequiredArgsConstructor
public class SearchController {

    private final SearchService searchService;

    /** 문장에서 해시태그 추출. 200 / 400 / 422 / 429 / 503 */
    @PostMapping("/search/parse")
    public ResponseEntity<SearchParseResponse> parse(@AuthenticationPrincipal UUID userId,
                                                     @Valid @RequestBody SearchParseRequest request) {
        return ResponseEntity.ok(searchService.parse(userId, request.query()));
    }
}
