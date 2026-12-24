package com.server.walwang_be.service;

import net.coobird.thumbnailator.Thumbnails;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Iterator;

/**
 * 업로드 이미지를 원본용·썸네일용 2벌로 만든다.
 *
 * JPEG로 다시 인코딩하는 과정에서 EXIF가 통째로 사라진다 —
 * 촬영 위치(GPS)가 사진에 박힌 채 공개 버킷에 올라가는 걸 막는 게 핵심이다.
 * 다만 EXIF의 회전 정보도 같이 날아가므로, 지우기 전에 회전을 픽셀에 먼저 반영한다
 * (Thumbnailator가 기본으로 해준다).
 */
@Component
public class ImageProcessor {

    /** 원본이라도 이 이상은 두지 않는다. 휴대폰 사진은 그냥 두면 수 MB다. */
    private static final int ORIGINAL_MAX_EDGE = 1600;
    private static final int THUMBNAIL_MAX_EDGE = 400;

    private static final double ORIGINAL_QUALITY = 0.85;
    private static final double THUMBNAIL_QUALITY = 0.75;

    /** 프로필 사진(KAN-41). 원 모양으로 작게만 보이므로 원본을 크게 둘 이유가 없다. */
    static final int PROFILE_MAX_EDGE = 512;
    private static final double PROFILE_QUALITY = 0.85;

    /**
     * 받아 주는 해상도 상한 (KAN-94). 메모리를 정하는 것은 파일 용량이 아니라 해상도다 —
     * 2MB JPEG 도 8000×6000 이면 풀었을 때 약 144MB 가 된다. 픽셀을 풀기 전에 헤더만 읽어 막는다.
     */
    static final int MAX_INPUT_EDGE = 8000;

    /** 원본과 썸네일 한 쌍. 항상 함께 만들어져 함께 저장된다. */
    public record ProcessedImage(byte[] original, byte[] thumbnail) {
    }

    public ProcessedImage process(MultipartFile file) {
        requireAcceptableResolution(file);
        try {
            byte[] original = resize(file, ORIGINAL_MAX_EDGE, ORIGINAL_QUALITY);
            byte[] thumbnail = resize(file, THUMBNAIL_MAX_EDGE, THUMBNAIL_QUALITY);
            return new ProcessedImage(original, thumbnail);
        } catch (IOException e) {
            throw new IllegalArgumentException("이미지를 읽을 수 없습니다.", e);
        }
    }

    /**
     * 프로필 사진 한 장. 리뷰 사진과 같이 JPEG로 다시 인코딩해 EXIF(GPS·기기 정보)를 지운다 —
     * 프로필 사진은 공개 범위와 상관없이 모든 이용자에게 보인다(처리방침 2-4).
     *
     * PNG 의 투명한 부분은 흰 배경 위에 얹는다. JPEG 에는 투명이 없어 그대로 바꾸면 검게 나온다.
     */
    public byte[] processProfile(MultipartFile file) {
        requireAcceptableResolution(file);
        try (InputStream in = file.getInputStream();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            // 먼저 그대로 읽는다. 이때 Thumbnailator 가 EXIF 회전을 픽셀에 반영한다.
            BufferedImage oriented = Thumbnails.of(in).scale(1.0).asBufferedImage();
            // size() 는 작은 사진도 목표 크기까지 키우므로, 클 때만 줄인다.
            BufferedImage scaled = Math.max(oriented.getWidth(), oriented.getHeight()) > PROFILE_MAX_EDGE
                    ? Thumbnails.of(oriented).size(PROFILE_MAX_EDGE, PROFILE_MAX_EDGE).keepAspectRatio(true).asBufferedImage()
                    : oriented;

            BufferedImage opaque = new BufferedImage(scaled.getWidth(), scaled.getHeight(), BufferedImage.TYPE_INT_RGB);
            Graphics2D g = opaque.createGraphics();
            try {
                g.setColor(Color.WHITE);
                g.fillRect(0, 0, opaque.getWidth(), opaque.getHeight());
                g.drawImage(scaled, 0, 0, null);
            } finally {
                g.dispose();
            }

            Thumbnails.of(opaque)
                    .scale(1.0)
                    .outputQuality(PROFILE_QUALITY)
                    .outputFormat("jpg")
                    .toOutputStream(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalArgumentException("이미지를 읽을 수 없습니다.", e);
        }
    }

    /** 헤더만 읽어 가로·세로를 본다. 긴 변이 MAX_INPUT_EDGE 를 넘으면 400. */
    static void requireAcceptableResolution(MultipartFile file) {
        try (InputStream in = file.getInputStream();
             ImageInputStream iis = ImageIO.createImageInputStream(in)) {
            Iterator<ImageReader> readers = iis == null ? null : ImageIO.getImageReaders(iis);
            if (readers == null || !readers.hasNext()) {
                throw new IllegalArgumentException("이미지를 읽을 수 없습니다.");
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(iis, true, true);
                int longEdge = Math.max(reader.getWidth(0), reader.getHeight(0));
                if (longEdge > MAX_INPUT_EDGE) {
                    throw new IllegalArgumentException(
                            "사진 해상도가 너무 큽니다. 긴 변 " + MAX_INPUT_EDGE + "px 이하로 올려 주세요.");
                }
            } finally {
                reader.dispose();
            }
        } catch (IOException e) {
            throw new IllegalArgumentException("이미지를 읽을 수 없습니다.", e);
        }
    }

    private byte[] resize(MultipartFile file, int maxEdge, double quality) throws IOException {
        try (InputStream in = file.getInputStream();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Thumbnails.of(in)
                    // 원본이 이미 작으면 억지로 키우지 않는다.
                    .size(maxEdge, maxEdge)
                    .keepAspectRatio(true)
                    .outputQuality(quality)
                    .outputFormat("jpg")
                    .toOutputStream(out);
            return out.toByteArray();
        }
    }
}
