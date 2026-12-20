package com.server.walwang_be.dto;

import com.server.walwang_be.entity.AvailabilityStatus;
import com.server.walwang_be.entity.DogSize;
import com.server.walwang_be.entity.StoreSizeStatus;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

/** KAN-83: 행이 없는 크기는 빈 배열 대신 UNKNOWN 으로 채운다. 응답 모양은 그대로다. */
class SizeStatusFillTest {

    @Test
    void 행이_하나도_없으면_두_크기_모두_UNKNOWN() {
        assertThat(SizeStatusResponse.fill(List.of(), null)).containsExactly(
                new SizeStatusResponse(DogSize.SMALL_MEDIUM, AvailabilityStatus.UNKNOWN, 0, 0),
                new SizeStatusResponse(DogSize.LARGE, AvailabilityStatus.UNKNOWN, 0, 0));
    }

    @Test
    void 있는_행은_그대로_쓰고_크기_순서를_지키며_size를_주면_그것만() {
        StoreSizeStatus large = mock(StoreSizeStatus.class);
        given(large.getSize()).willReturn(DogSize.LARGE);
        given(large.status()).willReturn(AvailabilityStatus.POSSIBLE);
        given(large.getPossibleCount()).willReturn(3);

        assertThat(SizeStatusResponse.fill(List.of(large), null)).extracting(SizeStatusResponse::size, SizeStatusResponse::status)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(DogSize.SMALL_MEDIUM, AvailabilityStatus.UNKNOWN),
                        org.assertj.core.groups.Tuple.tuple(DogSize.LARGE, AvailabilityStatus.POSSIBLE));
        assertThat(SizeStatusResponse.fill(List.of(large), DogSize.LARGE)).hasSize(1);
    }
}
