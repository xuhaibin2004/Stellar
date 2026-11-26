package com.stellarloft.identity.client;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.mail.api.AccountTokenMailRequest;
import com.stellarloft.mail.api.MailEnqueueResult;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AccountMailClientTest {

    private final AccountMailFeignApi feignApi = mock(AccountMailFeignApi.class);
    private final AccountMailClient client = new AccountMailClient(feignApi);

    @Test
    void tokenRequestCarriesDedupeKeyAndReturnsQueued() {
        when(feignApi.sendAccountToken(any())).thenReturn(ApiResponse.ok(MailEnqueueResult.queued(8L)));
        LocalDateTime expiresAt = LocalDateTime.now().plusHours(1);

        MailEnqueueResult result = client.sendAccountDeletionConfirmRequired(
                7L, "a@b.com", 9L, "https://example.test/confirm", expiresAt, "dedupe-1");

        ArgumentCaptor<AccountTokenMailRequest> captor = ArgumentCaptor.forClass(AccountTokenMailRequest.class);
        org.mockito.Mockito.verify(feignApi).sendAccountToken(captor.capture());
        assertThat(captor.getValue().dedupeKey()).isEqualTo("dedupe-1");
        assertThat(result.status()).isEqualTo("QUEUED");
    }

    @Test
    void bestEffortNoticeReturnsRealSkippedResult() {
        when(feignApi.sendAccountNotice(any())).thenReturn(ApiResponse.<MailEnqueueResult>fail(ErrorCode.INTERNAL_ERROR.getCode(), ErrorCode.INTERNAL_ERROR.getMessage()));

        MailEnqueueResult result = client.sendTwoFactorEnabledNotice(7L,
                "a@b.com", LocalDateTime.now(), "dedupe-2");

        assertThat(result.status()).isEqualTo("SKIPPED");
        assertThat(result.reason()).isEqualTo("REMOTE_50000");
    }

    @Test
    void requiredNoticeNeverPretendsFailureWasSent() {
        when(feignApi.sendAccountNotice(any())).thenReturn(ApiResponse.<MailEnqueueResult>fail(ErrorCode.INTERNAL_ERROR.getCode(), ErrorCode.INTERNAL_ERROR.getMessage()));

        assertThatThrownBy(() -> client.sendAccountNoticeRequired("TWO_FACTOR_ENABLED", 7L,
                "a@b.com", null, LocalDateTime.now(), "dedupe-2"))
                .isInstanceOf(BizException.class);
    }

    @Test
    void bestEffortTokenRpcFailureReturnsSkipped() {
        when(feignApi.sendAccountToken(any())).thenThrow(new RuntimeException("down"));

        MailEnqueueResult result = client.sendPasswordReset(7L, "a@b.com", 9L,
                "https://example.test/reset", LocalDateTime.now().plusHours(1), "dedupe-3");

        assertThat(result.status()).isEqualTo("SKIPPED");
        assertThat(result.reason()).isNotBlank();
    }
}
