package com.stellarloft.governance.service;

import com.stellarloft.governance.entity.ModerationLog;
import com.stellarloft.governance.map.ModerationLogMapper;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ModerationAuditReconciliationJobTest {

    @Test
    void stalePendingRowsBecomeUnknown() {
        ModerationLogMapper mapper = mock(ModerationLogMapper.class);
        ModerationLogService service = mock(ModerationLogService.class);
        ModerationLog row = new ModerationLog();
        row.setId(9L);
        row.setStatus("PENDING");
        row.setCreatedAt(LocalDateTime.now().minusMinutes(10));
        when(mapper.selectList(any())).thenReturn(List.of(row));

        new ModerationAuditReconciliationJob(mapper, service).reconcile();

        verify(service).markUnknown(org.mockito.ArgumentMatchers.eq(9L), any());
    }
}
