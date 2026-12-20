package com.server.walwang_be.dto;

/** 좋아요 결과. 누가 눌렀는지는 내보내지 않는다 — 개수와 내가 눌렀는지만(약관 제9조의2 4항). */
public record LikeResponse(long likeCount, boolean liked) {
}
