package com.server.walwang_be.service;

import com.server.walwang_be.client.SupabaseStorageClient;
import com.server.walwang_be.entity.ProfileVisibility;
import com.server.walwang_be.entity.User;
import com.server.walwang_be.repo.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * 프로필 공개 범위·프로필 사진 (KAN-41). 저장소·이미지 처리는 목이다.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ProfileServiceTest {

    private static final UUID ME = UUID.fromString("66666666-6666-6666-6666-666666666666");
    private static final String OLD_URL = "https://cdn.example/profiles/old.jpg";
    private static final String NEW_URL = "https://cdn.example/profiles/new.jpg";

    @Mock UserRepository userRepository;
    @Mock ImageProcessor imageProcessor;
    @Mock SupabaseStorageClient storageClient;
    @Mock TransactionTemplate transactionTemplate;

    ProfileService service;
    User me;

    @BeforeEach
    void setUp() {
        service = new ProfileService(userRepository, imageProcessor, storageClient, transactionTemplate);
        me = User.builder().email("me@example.com").password("hash").nickname("멍멍").build();
        ReflectionTestUtils.setField(me, "userId", ME);
        given(userRepository.findById(ME)).willReturn(Optional.of(me));
        given(transactionTemplate.execute(any())).willAnswer(inv ->
                inv.<TransactionCallback<?>>getArgument(0).doInTransaction(null));
        given(imageProcessor.processProfile(any())).willReturn(new byte[]{1, 2, 3});
        given(storageClient.upload(anyString(), any(), eq(MediaType.IMAGE_JPEG))).willReturn(NEW_URL);
    }

    @Test
    void 기본_공개_범위는_PRIVATE_이고_바꿀_수_있다() {
        assertThat(me.getProfileVisibility()).isEqualTo(ProfileVisibility.PRIVATE);

        service.changeVisibility(ME, ProfileVisibility.FRIENDS);

        assertThat(me.getProfileVisibility()).isEqualTo(ProfileVisibility.FRIENDS);
    }

    @Test
    void 사진을_바꾸면_새_파일을_올리고_주소를_바꾼_뒤_예전_파일을_지운다() {
        me.changeProfileImage(OLD_URL);

        String url = service.changeProfileImage(ME, jpeg(1024));

        assertThat(url).isEqualTo(NEW_URL);
        assertThat(me.getProfileImageUrl()).isEqualTo(NEW_URL);
        InOrder order = inOrder(storageClient);
        order.verify(storageClient).upload(startsWith("profiles/" + ME + "/"), any(), eq(MediaType.IMAGE_JPEG));
        order.verify(storageClient).deleteByPublicUrlQuietly(OLD_URL);
    }

    @Test
    void DB_저장이_실패하면_방금_올린_파일을_지운다() {
        // given(mock.execute(any())) 형태는 스텁을 만들 때 execute(null)을 실제로 불러 setUp 의 answer 가 NPE 를 낸다.
        willThrow(new RuntimeException("db down")).given(transactionTemplate).execute(any());

        assertThatThrownBy(() -> service.changeProfileImage(ME, jpeg(1024)))
                .isInstanceOf(RuntimeException.class);
        verify(storageClient).deleteByPublicUrlQuietly(NEW_URL);
    }

    @Test
    void 저장소_업로드가_실패하면_DB_는_건드리지_않는다() {
        willThrow(new SupabaseStorageClient.StorageUnavailableException("x", null))
                .given(storageClient).upload(anyString(), any(), any());

        assertThatThrownBy(() -> service.changeProfileImage(ME, jpeg(1024)))
                .isInstanceOf(SupabaseStorageClient.StorageUnavailableException.class);
        verifyNoInteractions(transactionTemplate);
    }

    @Test
    void JPEG_PNG_가_아니면_400() {
        MockMultipartFile gif = new MockMultipartFile("image", "a.gif", "image/gif", new byte[10]);

        assertThatThrownBy(() -> service.changeProfileImage(ME, gif))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(imageProcessor, storageClient);
    }

    @Test
    void 사진이_15MB_를_넘으면_413() {
        assertThatThrownBy(() -> service.changeProfileImage(ME, jpeg((int) ProfileService.MAX_IMAGE_BYTES + 1)))
                .isInstanceOf(ProfileService.ImageTooLargeException.class);
        verifyNoInteractions(imageProcessor, storageClient);
    }

    @Test
    void 사진을_지우면_기본_이미지로_돌리고_파일도_지운다() {
        me.changeProfileImage(OLD_URL);

        service.removeProfileImage(ME);

        assertThat(me.getProfileImageUrl()).isNull();
        verify(storageClient).deleteByPublicUrlQuietly(OLD_URL);
    }

    @Test
    void 사진이_없어도_지우기는_성공한다() {
        service.removeProfileImage(ME);

        verify(storageClient).deleteByPublicUrlQuietly(null);   // 빈 주소는 deleteByPublicUrlQuietly 가 그냥 넘긴다
        verify(storageClient, never()).upload(anyString(), any(), any());
    }

    private static MockMultipartFile jpeg(int size) {
        return new MockMultipartFile("image", "me.jpg", MediaType.IMAGE_JPEG_VALUE, new byte[size]);
    }
}
