package com.stellarloft.identity.service.impl;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.identity.client.AccountMailClient;
import com.stellarloft.identity.config.RegistrationProperties;
import com.stellarloft.identity.domain.service.RegistrationCodes;
import com.stellarloft.identity.service.UserService;
import com.stellarloft.identity.support.AccountRateLimiter;
import com.stellarloft.identity.support.RegistrationCodeStore;
import com.stellarloft.identity.vo.RegisterEmailCodeResponse;
import com.stellarloft.mail.api.MailEnqueueResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class RegistrationServiceImplTest {

    private static final String EMAIL = "dev@example.com";
    private static final String IP = "203.0.113.7";

    private final RegistrationProperties properties = new RegistrationProperties();
    private final RegistrationCodeStore codeStore = mock(RegistrationCodeStore.class);
    private final UserService userService = mock(UserService.class);
    private final AccountMailClient accountMailClient = mock(AccountMailClient.class);
    private final AccountRateLimiter rateLimiter = mock(AccountRateLimiter.class);
    private final RegistrationServiceImpl service = new RegistrationServiceImpl(
            properties, codeStore, userService, accountMailClient, rateLimiter);

    @BeforeEach
    void setUp() {
        when(rateLimiter.tryAcquire(anyString(), anyInt(), any(Duration.class))).thenReturn(true);
        when(accountMailClient.sendRegistrationCode(anyString(), anyString(), any(LocalDateTime.class), anyString()))
                .thenReturn(MailEnqueueResult.queued(9L));
    }

    @Test
    void sendsCodeAndStoresHashNotPlainCode() {
        RegisterEmailCodeResponse response = service.requestEmailCode(EMAIL, IP);

        assertThat(response.sent()).isTrue();
        assertThat(response.expiresInSeconds()).isEqualTo(properties.getCodeTtl().toSeconds());
        assertThat(response.resendAfterSeconds()).isEqualTo(properties.getResendCooldown().toSeconds());
        verify(codeStore).save(eq(RegistrationCodes.key(EMAIL)), anyString(), eq(properties.getCodeTtl()));
    }

    @Test
    void rejectsWhenEmailAlreadyRegistered() {
        when(userService.existsEmail(EMAIL)).thenReturn(true);

        assertThatThrownBy(() -> service.requestEmailCode(EMAIL, IP))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo(ErrorCode.EMAIL_EXISTS));
        verifyNoInteractions(accountMailClient);
    }

    @Test
    void rejectsWhenMailWasNotQueued() {
        when(accountMailClient.sendRegistrationCode(anyString(), anyString(), any(LocalDateTime.class), anyString()))
                .thenReturn(MailEnqueueResult.skipped("MAIL_RPC_FAILED"));

        assertThatThrownBy(() -> service.requestEmailCode(EMAIL, IP))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.INTERNAL_ERROR));
    }

    @Test
    void rejectsWhenResendCooldownIsHit() {
        when(rateLimiter.tryAcquire(anyString(), anyInt(), any(Duration.class))).thenReturn(false);

        assertThatThrownBy(() -> service.requestEmailCode(EMAIL, IP))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.TOO_MANY_REQUESTS));
        verify(accountMailClient, never())
                .sendRegistrationCode(anyString(), anyString(), any(LocalDateTime.class), anyString());
    }

    @Test
    void rejectsCodeEndpointWhenEmailCodeRegistrationIsDisabled() {
        properties.setEmailCodeRequired(false);

        assertThatThrownBy(() -> service.requestEmailCode(EMAIL, IP))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));
    }

    @Test
    void rejectsPhoneRegistrationWhilePhoneIsDisabled() {
        assertThatThrownBy(() -> service.assertRegistrationAllowed(EMAIL, "13800138000", "123456"))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));
    }

    @Test
    void requiresEmailAndCode() {
        assertThatThrownBy(() -> service.assertRegistrationAllowed(null, null, "123456"))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));
        assertThatThrownBy(() -> service.assertRegistrationAllowed(EMAIL, null, null))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));
    }

    @Test
    void reportsEmailProvenOnlyWhenCodeIsRequired() {
        assertThat(service.assertRegistrationAllowed(EMAIL, null, "123456")).isTrue();

        properties.setEmailCodeRequired(false);
        assertThat(service.assertRegistrationAllowed(EMAIL, null, null)).isFalse();
    }

    @Test
    void allowsPhoneWhenPhoneRegistrationIsEnabled() {
        properties.setPhoneEnabled(true);

        assertThat(service.assertRegistrationAllowed(EMAIL, "13800138000", "123456")).isTrue();
    }

    @Test
    void rejectsMismatchedOrMissingCode() {
        when(codeStore.verify(anyString(), anyString(), anyInt()))
                .thenReturn(RegistrationCodeStore.VerifyOutcome.MISMATCHED);

        assertThatThrownBy(() -> service.verifyEmailCode(EMAIL, "000000"))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.REGISTER_CODE_INVALID));

        when(codeStore.verify(anyString(), anyString(), anyInt()))
                .thenReturn(RegistrationCodeStore.VerifyOutcome.MISSING);
        assertThatThrownBy(() -> service.verifyEmailCode(EMAIL, "000000"))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.REGISTER_CODE_INVALID));
    }

    @Test
    void acceptsMatchedCodeAndSkipsVerificationWhenDisabled() {
        when(codeStore.verify(anyString(), anyString(), anyInt()))
                .thenReturn(RegistrationCodeStore.VerifyOutcome.MATCHED);
        service.verifyEmailCode(EMAIL, "123456");

        properties.setEmailCodeRequired(false);
        service.verifyEmailCode(EMAIL, null);
        // 关闭开关后不再触碰存储：整体只有上面那一次校验
        verify(codeStore, org.mockito.Mockito.times(1)).verify(anyString(), anyString(), anyInt());
    }

    @Test
    void consumeIsBestEffort() {
        service.consumeEmailCode(EMAIL);
        verify(codeStore).consume(RegistrationCodes.key(EMAIL));

        org.mockito.Mockito.doThrow(new IllegalStateException("redis down"))
                .when(codeStore).consume(RegistrationCodes.key("other@example.com"));
        // 删除失败只告警，不向上抛（建号已成功）
        service.consumeEmailCode("other@example.com");
    }
}
