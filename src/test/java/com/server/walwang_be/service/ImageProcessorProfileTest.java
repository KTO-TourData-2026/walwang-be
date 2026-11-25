package com.server.walwang_be.service;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 프로필 사진 처리 (KAN-41). 실제 Thumbnailator 로 돌린다.
 */
class ImageProcessorProfileTest {

    private final ImageProcessor processor = new ImageProcessor();

    @Test
    void 긴_변을_512px_로_줄이고_JPEG_로_다시_인코딩한다() throws IOException {
        byte[] out = processor.processProfile(png(2000, 1000, false));

        BufferedImage image = ImageIO.read(new ByteArrayInputStream(out));
        assertThat(Math.max(image.getWidth(), image.getHeight())).isEqualTo(ImageProcessor.PROFILE_MAX_EDGE);
        // JPEG 시작 표식(SOI)
        assertThat(out[0]).isEqualTo((byte) 0xFF);
        assertThat(out[1]).isEqualTo((byte) 0xD8);
    }

    @Test
    void 작은_사진은_키우지_않는다() throws IOException {
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(processor.processProfile(png(200, 100, false))));

        assertThat(image.getWidth()).isEqualTo(200);
    }

    @Test
    void PNG_의_투명한_부분은_검지_않고_희다() throws IOException {
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(processor.processProfile(png(100, 100, true))));

        int rgb = image.getRGB(0, 0);
        int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;
        assertThat(Math.min(r, Math.min(g, b))).isGreaterThan(240);
    }

    @Test
    void 이미지가_아니면_400() {
        MockMultipartFile notImage = new MockMultipartFile("image", "x.png", "image/png", "hello".getBytes());

        assertThatThrownBy(() -> processor.processProfile(notImage))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /** transparent=true 면 전부 투명한 PNG. 아니면 빨간 PNG. */
    private static MockMultipartFile png(int width, int height, boolean transparent) throws IOException {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        if (!transparent) {
            for (int x = 0; x < width; x++) {
                for (int y = 0; y < height; y++) {
                    image.setRGB(x, y, 0xFFFF0000);
                }
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return new MockMultipartFile("image", "p.png", "image/png", out.toByteArray());
    }
}
