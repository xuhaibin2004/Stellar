package com.stellarloft.mail.service.impl;

import com.stellarloft.mail.config.MailProperties;
import com.stellarloft.mail.domain.service.MailTransportException;
import com.stellarloft.mail.entity.EmailOutbox;
import com.stellarloft.mail.map.EmailOutboxMapper;
import com.stellarloft.mail.service.EmailSuppressionService;
import jakarta.mail.SendFailedException;
import jakarta.mail.internet.InternetAddress;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EmailDeliveryFailureHandlerTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 26, 12, 0);
    private final EmailOutboxMapper mapper = mock(EmailOutboxMapper.class);
    private final EmailSuppressionService suppressionService = mock(EmailSuppressionService.class);
    private final MailProperties properties = new MailProperties();
    private final EmailDeliveryFailureHandler handler =
            new EmailDeliveryFailureHandler(mapper, suppressionService, properties);
    private final EmailOutbox row = row();

    @Test
    void uncertainFailureAfterStartIsUnknown() {
        EmailDeliveryFailureHandler.Result result = handler.handle(row, "token",
                new MailTransportException("timeout", null), true, NOW);

        assertThat(result).isEqualTo(EmailDeliveryFailureHandler.Result.UNKNOWN);
        verify(mapper).markUnknown(1L, "token", "MailTransportException: timeout", NOW);
        verify(mapper, never()).markRetry(any(), anyString(), anyString(), anyInt(), any(), any(), any());
    }

    @Test
    void explicitlyRejectedTransportCanRetry() {
        EmailDeliveryFailureHandler.Result result = handler.handle(row, "token",
                MailTransportException.notAccepted("refused", null), true, NOW);

        assertThat(result).isEqualTo(EmailDeliveryFailureHandler.Result.RETRIED);
        verify(mapper).markRetry(org.mockito.ArgumentMatchers.eq(1L), org.mockito.ArgumentMatchers.eq("token"),
                org.mockito.ArgumentMatchers.eq("PENDING"), org.mockito.ArgumentMatchers.eq(1), any(), any(), eq(NOW));
    }

    @Test
    void staleWorkerCannotWritePermanentFailureOrSuppression() {
        SendFailedException bounce = new SendFailedException("rejected", null, null, null,
                new InternetAddress[]{new InternetAddress()});

        handler.handle(row, "stale", bounce, true, NOW);

        verify(mapper).markPermanentFailure(1L, "stale", 1, "SendFailedException: rejected", NOW);
        verify(suppressionService, never()).recordBounce(any(), any(), any());
    }

    @Test
    void acceptedHardBounceWritesFailureAndSuppression() {
        SendFailedException bounce = new SendFailedException("rejected", null, null, null,
                new InternetAddress[]{new InternetAddress()});
        when(mapper.markPermanentFailure(1L, "token", 1, "SendFailedException: rejected", NOW)).thenReturn(1);

        assertThat(handler.handle(row, "token", bounce, true, NOW))
                .isEqualTo(EmailDeliveryFailureHandler.Result.FAILED);
        verify(suppressionService).recordBounce("a@b.com", 7L, 1L);
    }

    private static EmailOutbox row() {
        EmailOutbox row = new EmailOutbox();
        row.setId(1L);
        row.setUserId(7L);
        row.setToEmail("a@b.com");
        row.setAttempts(1);
        return row;
    }
}
