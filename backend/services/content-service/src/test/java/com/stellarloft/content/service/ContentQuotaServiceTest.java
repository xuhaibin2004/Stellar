package com.stellarloft.content.service;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.content.api.QuotaType;
import com.stellarloft.content.map.ContentQuotaMapper;
import com.stellarloft.identity.api.ReputationLevel;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ContentQuotaServiceTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-25T00:00:00Z"), ZoneOffset.UTC);

    private final ContentQuotaMapper mapper = mock(ContentQuotaMapper.class);
    private final ContentQuotaService service = new ContentQuotaService(mapper, CLOCK);

    @Test
    void existingRowBelowLimitIsReservedByConditionalUpdate() {
        when(mapper.incrementIfBelow(7L, java.time.LocalDate.of(2026, 11, 25),
                QuotaType.COMMENT.name(), 20)).thenReturn(1);

        service.reserve(7L, ReputationLevel.L1, QuotaType.COMMENT);

        verify(mapper).incrementIfBelow(7L, java.time.LocalDate.of(2026, 11, 25),
                QuotaType.COMMENT.name(), 20);
        verify(mapper, never()).insertInitial(any(), any(), any());
    }

    @Test
    void firstSubmissionInsertsInitialRow() {
        when(mapper.incrementIfBelow(any(), any(), any(), anyInt())).thenReturn(0);
        when(mapper.insertInitial(7L, java.time.LocalDate.of(2026, 11, 25), QuotaType.POST.name()))
                .thenReturn(1);

        service.reserve(7L, ReputationLevel.L1, QuotaType.POST);

        verify(mapper).insertInitial(7L, java.time.LocalDate.of(2026, 11, 25), QuotaType.POST.name());
    }

    @Test
    void concurrentFirstSubmissionRetriesUpdateAfterDuplicateKey() {
        when(mapper.incrementIfBelow(7L, java.time.LocalDate.of(2026, 11, 25),
                QuotaType.ANSWER.name(), 5)).thenReturn(0, 1);
        when(mapper.insertInitial(7L, java.time.LocalDate.of(2026, 11, 25), QuotaType.ANSWER.name()))
                .thenThrow(new DuplicateKeyException("pk"));

        service.reserve(7L, ReputationLevel.L1, QuotaType.ANSWER);

        verify(mapper, org.mockito.Mockito.times(2))
                .incrementIfBelow(7L, java.time.LocalDate.of(2026, 11, 25), QuotaType.ANSWER.name(), 5);
    }

    @Test
    void quotaDayBoundaryFollowsShanghaiNotUtc() {
        // 2026-11-24T16:30Z == 2026-11-25 00:30 Asia/Shanghai：UTC 日期仍是 24 日
        ContentQuotaMapper edgeMapper = mock(ContentQuotaMapper.class);
        Clock shanghaiEdge = Clock.fixed(Instant.parse("2026-11-24T16:30:00Z"), ZoneOffset.UTC);
        ContentQuotaService edge = new ContentQuotaService(edgeMapper, shanghaiEdge);
        when(edgeMapper.incrementIfBelow(7L, java.time.LocalDate.of(2026, 11, 25),
                QuotaType.COMMENT.name(), 20)).thenReturn(1);

        edge.reserve(7L, ReputationLevel.L1, QuotaType.COMMENT);

        verify(edgeMapper).incrementIfBelow(7L, java.time.LocalDate.of(2026, 11, 25),
                QuotaType.COMMENT.name(), 20);
    }

    @Test
    void overLimitThrowsExistingQuotaError() {
        when(mapper.incrementIfBelow(eq(7L), any(), eq(QuotaType.COMMENT.name()), eq(20))).thenReturn(0);
        when(mapper.insertInitial(eq(7L), any(), eq(QuotaType.COMMENT.name())))
                .thenThrow(new DuplicateKeyException("pk"));

        assertThatThrownBy(() -> service.reserve(7L, ReputationLevel.L1, QuotaType.COMMENT))
                .isInstanceOf(BizException.class)
                .satisfies(e -> org.assertj.core.api.Assertions.assertThat(
                        ((BizException) e).getErrorCode()).isEqualTo(ErrorCode.TOO_MANY_REQUESTS));
    }
}
