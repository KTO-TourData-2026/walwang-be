package com.server.walwang_be.service;

import com.server.walwang_be.client.ReceiptOcrClient;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Optional;

/**
 * 영수증 지문 (KAN-52, 처리방침 "사업자등록번호·거래일시·승인번호·결제 금액의 해시").
 *
 * 같은 영수증이 OCR 마다 조금 다르게 읽혀도 같은 지문이 나오도록 먼저 다듬는다:
 * 사업자등록번호·거래일시·결제 금액은 숫자만, 승인번호는 영문·숫자만(대문자).
 * 4개 중 하나라도 비면 지문을 만들지 않는다 — 일부만으로 만든 지문은 다른 영수증과 겹칠 수 있다.
 */
public final class ReceiptFingerprints {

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
