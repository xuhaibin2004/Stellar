package com.stellarloft.identity.service;

import com.stellarloft.common.api.stats.IdentityStatsSnapshot;
import com.stellarloft.identity.map.IdentityStatisticsMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * identity 统计快照口径回归（Phase 4 P2-3）。
 *
 * <p>核心约束：{@code exportsTotal} 必须严格等于四态之和。治理看板会剔除未知 status
 * 的脏行，如果这里对全部 status 求和，一旦库里出现非法状态，运营看到的总数就永远
 * 大于分项之和。
 */
class IdentityStatisticsServiceTest {

    private final IdentityStatisticsMapper mapper = mock(IdentityStatisticsMapper.class);
    private final IdentityStatisticsService service = new IdentityStatisticsService(mapper);

    @Test
    @DisplayName("未知导出状态不计入 exportsTotal：总数必须等于四态之和")
    void unknownExportStatusIsExcludedFromTotal() {
        when(mapper.userCounters()).thenReturn(Map.of());
        when(mapper.exportStatusCounts()).thenReturn(List.of(
                exportRow("PENDING", 2), exportRow("COMPLETED", 5), exportRow("CORRUPTED", 3)));
        when(mapper.pendingDeletionCount()).thenReturn(1L);
        when(mapper.exportWindow7d(any())).thenReturn(4L);

        IdentityStatsSnapshot snapshot = service.snapshot(LocalDate.of(2026, 12, 4), 0);

        assertThat(snapshot.lifecycle().exportsTotal())
                .as("CORRUPTED 是脏数据，计入总数会让总数与看板四态之和永久对不上")
                .isEqualTo(7);
        // 原始分布仍原样下发，由调用方决定是否展示 / 告警
        assertThat(snapshot.lifecycle().exportStatusCounts()).containsEntry("CORRUPTED", 3);
    }

    @Test
    @DisplayName("大小写混写的合法状态仍计入总数")
    void lowercaseStatusStillCounts() {
        when(mapper.userCounters()).thenReturn(Map.of());
        when(mapper.exportStatusCounts()).thenReturn(List.of(
                exportRow("pending", 2), exportRow("Failed", 1)));
        when(mapper.pendingDeletionCount()).thenReturn(0L);
        when(mapper.exportWindow7d(any())).thenReturn(0L);

        assertThat(service.snapshot(LocalDate.of(2026, 12, 4), 0).lifecycle().exportsTotal())
                .isEqualTo(3);
    }

    @Test
    @DisplayName("无导出记录时总数为 0，分布为空 Map")
    void emptyExportCountsAreZero() {
        when(mapper.userCounters()).thenReturn(Map.of());
        when(mapper.exportStatusCounts()).thenReturn(List.of());
        when(mapper.pendingDeletionCount()).thenReturn(0L);
        when(mapper.exportWindow7d(any())).thenReturn(0L);

        IdentityStatsSnapshot.Lifecycle lifecycle = service.snapshot(LocalDate.of(2026, 12, 4), 0).lifecycle();

        assertThat(lifecycle.exportsTotal()).isZero();
        assertThat(lifecycle.exportStatusCounts()).isEmpty();
    }

    private static Map<String, Object> exportRow(String status, int count) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("status", status);
        row.put("c", count);
        return row;
    }
}
