package com.server.walwang_be.service;

import com.server.walwang_be.client.SupabaseStorageClient;
import com.server.walwang_be.entity.ProfileVisibility;
import com.server.walwang_be.entity.User;
import com.server.walwang_be.repo.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.util.Set;
import java.util.UUID;

/**
 * 프로필 공개 범위와 프로필 사진 (KAN-41).
 *
 * 공개 범위는 여권(도장·원본 사진·일기)과 도장 수에만 적용된다. 리뷰·리뷰 목록·닉네임·프로필 사진은
 * 공개 범위와 상관없이 보인다(약관 9조 5항, 처리방침 10조 ②). 기본값 PRIVATE.
 *
 * 프로필 사진은 다시 인코딩해 EXIF(GPS 등)를 지운 사본만 저장한다(ImageProcessor.processProfile).
 * 저장소 업로드는 트랜잭션 밖에서 한다 — 저장소가 느려도 DB 커넥션을 붙잡지 않게(KAN-75).
 * 순서: 새 파일 업로드 → DB 에 새 주소 → 커밋 뒤 예전 파일 삭제.
 *   DB 저장이 실패하면 방금 올린 파일을 지운다. 예전 파일 삭제가 실패해도 사진 변경은 성공이다(고아 파일로 남고 로그).
 * 파일 이름은 매번 새로 만든다 — 같은 주소를 덮어쓰면 앱·CDN 캐시에 옛 사진이 남는다.
 */
@Service
@RequiredArgsConstructor
public class ProfileService {

    /** API 명세 15MB. 서블릿 multipart 한도가 이보다 작으면 거기서 먼저 413 이 난다. */
    static final long MAX_IMAGE_BYTES = 15L * 1024 * 1024;
    private static final Set<String> ALLOWED_IMAGE_TYPES =
            Set.of(MediaType.IMAGE_JPEG_VALUE, MediaType.IMAGE_PNG_VALUE);

    private final UserRepository userRepository;
    private final ImageProcessor imageProcessor;
    private final SupabaseStorageClient storageClient;
    private final TransactionTemplate transactionTemplate;

    /** PATCH /user/me/settings */
    @Transactional
    public void changeVisibility(UUID userId, ProfileVisibility visibility) {
        loadUser(userId).changeProfileVisibility(visibility);
    }

    /** PUT /user/me/profile-image. 새 사진의 공개 주소를 돌려준다. */
    public String changeProfileImage(UUID userId, MultipartFile image) {
        validate(image);
        byte[] jpeg = imageProcessor.processProfile(image);
        String path = "profiles/%s/%s.jpg".formatted(userId, UUID.randomUUID());
        String newUrl = storageClient.upload(path, jpeg, MediaType.IMAGE_JPEG);

        String oldUrl;
        try {
            oldUrl = transactionTemplate.execute(status -> {
                User user = loadUser(userId);
                String previous = user.getProfileImageUrl();
                user.changeProfileImage(newUrl);
                return previous;
            });
        } catch (RuntimeException e) {
            // DB 에 주소가 남지 않았으니 방금 올린 파일은 아무도 가리키지 않는다.
            storageClient.deleteByPublicUrlQuietly(newUrl);
            throw e;
        }

        storageClient.deleteByPublicUrlQuietly(oldUrl);
        return newUrl;
    }

    /** DELETE /user/me/profile-image. 사진이 없어도 200(멱등). 파일은 커밋 뒤에 지운다. */
    public void removeProfileImage(UUID userId) {
        String oldUrl = transactionTemplate.execute(status -> {
            User user = loadUser(userId);
            String previous = user.getProfileImageUrl();
            user.removeProfileImage();
            return previous;
        });
        storageClient.deleteByPublicUrlQuietly(oldUrl);
    }

    private void validate(MultipartFile image) {
        if (image == null || image.isEmpty()) {
            throw new IllegalArgumentException("이미지를 선택해 주세요.");
        }
        if (!ALLOWED_IMAGE_TYPES.contains(image.getContentType())) {
            throw new IllegalArgumentException("JPEG 또는 PNG 이미지만 올릴 수 있습니다.");
        }
        if (image.getSize() > MAX_IMAGE_BYTES) {
            throw new ImageTooLargeException("이미지는 15MB 이하여야 합니다.");
        }
    }

    private User loadUser(UUID userId) {
        return userRepository.findById(userId)
                .orElseThrow(() -> new BadCredentialsException("존재하지 않는 사용자입니다."));
    }

    /** 15MB 초과 → 413. */
    public static class ImageTooLargeException extends RuntimeException {
        public ImageTooLargeException(String message) {
            super(message);
        }
    }
}
