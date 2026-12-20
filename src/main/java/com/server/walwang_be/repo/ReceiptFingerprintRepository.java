package com.server.walwang_be.repo;

import com.server.walwang_be.entity.ReceiptFingerprint;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ReceiptFingerprintRepository extends JpaRepository<ReceiptFingerprint, String> {

    boolean existsByImageHash(String imageHash);
}
