package com.server.walwang_be.service;

import com.server.walwang_be.client.ReceiptOcrClient;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * 영수증 지문 (KAN-52, 처리방침 "사업자등록번호·거래일시·승인번호·결제 금액의 해시").
 *
 * 같은 영수증이 OCR 마다 조금 다르게 읽혀도 같은 지문이 나오도록 먼저 다듬는다:
 * 사업자등록번호·거래일시·결제 금액은 숫자만, 승인번호는 영문·숫자만(대문자).
 * 4개 중 하나라도 비면 지문을 만들지 않는다 — 일부만으로 만든 지문은 다른 영수증과 겹칠 수 있다.
 */
public final class ReceiptFingerprints {

    private static final Pattern HEX_64 = Pattern.compile("[0-9a-f]{64}");

    private ReceiptFingerprints() {
    }

    public static Optional<String> of(ReceiptOcrClient.ReceiptFields fields) {
        if (fields == null) {
            return Optional.empty();
        }
        String business = digits(fields.businessNumber());
        String transactedAt = digits(fields.transactedAt());
        String approval = alnum(fields.approvalNumber());
        String amount = digits(fields.totalAmount());
        if (business.isEmpty() || transactedAt.isEmpty() || approval.isEmpty() || amount.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(sha256(String.join("|", business, transactedAt, approval, amount)
                .getBytes(StandardCharsets.UTF_8)));
    }

    /**
     * AI 가 보낸 지문. SHA-256 16진수 64자만 받는다 — receipt_fingerprints.fingerprint 가 64자 PK 라
     * 다른 모양이 오면 저장에서 터진다. 대소문자만 다르면 같은 지문으로 본다.
     */
    public static Optional<String> fromAi(String value) {
        if (value == null) {
            return Optional.empty();
        }
        String normalized = value.strip().toLowerCase(Locale.ROOT);
        return HEX_64.matcher(normalized).matches() ? Optional.of(normalized) : Optional.empty();
    }

    /** 영수증 이미지 바이트의 해시. 같은 사진을 다시 올렸는지 본다. */
    public static String imageHash(byte[] image) {
        return sha256(image);
    }

    private static String digits(String value) {
        return value == null ? "" : value.replaceAll("\\D", "");
    }

    private static String alnum(String value) {
        return value == null ? "" : value.replaceAll("[^0-9A-Za-z]", "").toUpperCase(Locale.ROOT);
    }

    private static String sha256(byte[] value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
