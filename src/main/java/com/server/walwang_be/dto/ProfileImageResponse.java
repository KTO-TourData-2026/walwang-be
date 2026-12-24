package com.server.walwang_be.dto;

/** PUT /user/me/profile-image 응답. EXIF 를 지운 사본의 공개 주소. */
public record ProfileImageResponse(String profileImageUrl) {
}
