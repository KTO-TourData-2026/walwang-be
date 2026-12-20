package com.server.walwang_be.service;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** KAN-94: 긴 변 8000px 를 넘으면 픽셀을 풀기 전에 거절한다. */
class ImageResolutionLimitTest {

    @Test
    void 긴_변이_8000을_넘으면_400() throws IOException {
        MockMultipartFile tooWide = png(ImageProcessor.MAX_INPUT_EDGE + 1, 1);
        assertThatThrownBy(() -> ImageProcessor.requireAcceptableResolution(tooWide))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("해상도");
    }

    @Test
    void 긴_변이_8000이면_통과한다() throws IOException {
        MockMultipartFile ok = png(1, ImageProcessor.MAX_INPUT_EDGE);
        assertThatCode(() -> ImageProcessor.requireAcceptableResolution(ok)).doesNotThrowAnyException();
    }

    @Test
    void 이미지가_아니면_400() {
        MockMultipartFile text = new MockMultipartFile("photo", "a.jpg", "image/jpeg", "hello".getBytes());
        assertThatThrownBy(() -> ImageProcessor.requireAcceptableResolution(text))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static MockMultipartFile png(int width, int height) throws IOException {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_BYTE_GRAY);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return new MockMultipartFile("photo", "a.png", "image/png", out.toByteArray());
    }
}
