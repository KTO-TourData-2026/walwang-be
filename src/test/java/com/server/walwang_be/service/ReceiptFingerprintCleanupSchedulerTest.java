package com.server.walwang_be.service;

import com.server.walwang_be.repo.ReceiptFingerprintRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/** KAN-52: 영수증 지문은 등록일로부터 1년(처리방침 4조). */
class ReceiptFingerprintCleanupSchedulerTest {

    @Test
    void 일년이_지난_지문만_지운다() {
        ReceiptFingerprintRepository repository = mock(ReceiptFingerprintRepository.class);
        Instant before = Instant.now();

        new ReceiptFingerprintCleanupScheduler(repository).purgeExpired();

        ArgumentCaptor<Instant> threshold = ArgumentCaptor.forClass(Instant.class);
        verify(repository).deleteCreatedBefore(threshold.capture());
        assertThat(threshold.getValue()).isBetween(
                before.minus(Duration.ofDays(365)).minusSeconds(5),
                Instant.now().minus(Duration.ofDays(365)));
    }
}
