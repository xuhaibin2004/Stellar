package com.stellarloft.identity.service;

import com.stellarloft.identity.entity.LoginAudit;
import com.stellarloft.identity.map.LoginAuditMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LoginAuditRecorderTest {

    /** Asia/Shanghai 固定时钟：与改造后写入端统一时区口径一致（文档 5.3） */
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 29, 3, 20);
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private final LoginAuditMapper mapper = mock(LoginAuditMapper.class);
    private final LoginAuditRecorder recorder = new LoginAuditRecorder(mapper, Clock.fixed(
            NOW.atZone(ZONE).toInstant(), ZONE));

    private LoginAudit captured() {
        ArgumentCaptor<LoginAudit> captor = ArgumentCaptor.forClass(LoginAudit.class);
        verify(mapper).insert(captor.capture());
        return captor.getValue();
    }

    @Test
    void storesMaskedAccountOnly() {
        recorder.record(7L, "alice@example.com", LoginAuditRecorder.FAILED, "BAD_CREDENTIALS",
                "203.0.113.7", "Mozilla/5.0");

        LoginAudit row = captured();
        assertThat(row.getAccountMasked()).isEqualTo("a***@example.com");
        assertThat(row.getAccountMasked()).doesNotContain("alice@");
        assertThat(row.getUserId()).isEqualTo(7L);
        assertThat(row.getResult()).isEqualTo(LoginAuditRecorder.FAILED);
        assertThat(row.getReason()).isEqualTo("BAD_CREDENTIALS");
        assertThat(row.getClientIp()).isEqualTo("203.0.113.7");
        assertThat(row.getCreatedAt()).isEqualTo(NOW);
    }

    @Test
    void truncatesUserAgentToColumnWidth() {
        recorder.record(null, "stellar_dev", LoginAuditRecorder.RATE_LIMITED, "TOO_MANY_REQUESTS",
                "203.0.113.7", "u".repeat(400));

        assertThat(captured().getUserAgent()).hasSize(255);
    }

    @Test
    void fallsBackToUnknownWhenIpMissing() {
        recorder.record(null, "stellar_dev", LoginAuditRecorder.RATE_LIMITED, "TOO_MANY_REQUESTS", null, null);

        LoginAudit row = captured();
        assertThat(row.getClientIp()).isEqualTo("unknown");
        assertThat(row.getUserAgent()).isNull();
        assertThat(row.getUserId()).isNull();
    }

    @Test
    void swallowsMapperFailureSoLoginNeverBreaks() {
        when(mapper.insert(any(LoginAudit.class))).thenThrow(new IllegalStateException("table missing"));

        assertThatCode(() -> recorder.record(7L, "alice@example.com", LoginAuditRecorder.SUCCESS, null,
                "203.0.113.7", "UA")).doesNotThrowAnyException();
    }

    @Test
    void swallowsAnyRuntimeFailure() {
        doThrow(new RuntimeException("db down")).when(mapper).insert(any(LoginAudit.class));

        assertThatCode(() -> recorder.record(null, "x", LoginAuditRecorder.FAILED, "BAD_CREDENTIALS",
                "1.2.3.4", "UA")).doesNotThrowAnyException();
    }
}
