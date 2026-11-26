package com.stellarloft.identity.service.impl;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.identity.api.ContentPurgeResult;
import com.stellarloft.identity.api.UserDeletionParticipant;
import com.stellarloft.identity.client.AccountMailClient;
import com.stellarloft.identity.config.MailClientProperties;
import com.stellarloft.identity.domain.service.AccountTokenPurpose;
import com.stellarloft.identity.entity.AccountToken;
import com.stellarloft.identity.entity.User;
import com.stellarloft.identity.map.UserMapper;
import com.stellarloft.identity.service.AccountRemoteDataPurger;
import com.stellarloft.identity.service.AccountTokenService;
import com.stellarloft.identity.service.ContentPurgeAdjustmentApplier;
import com.stellarloft.identity.service.UserService;
import com.stellarloft.identity.vo.AccountDeletionConfirmResponse;
import com.stellarloft.identity.vo.AccountDeletionRequestResponse;
import com.stellarloft.mail.api.MailEnqueueResult;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AccountDeletionServiceImplTest {

    private final UserService userService = mock(UserService.class);
    private final UserMapper userMapper = mock(UserMapper.class);
    private final AccountTokenService tokenService = mock(AccountTokenService.class);
    private final AccountMailClient mailClient = mock(AccountMailClient.class);
    private final PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
    private final com.stellarloft.identity.api.TwoFactorService twoFactorService =
            mock(com.stellarloft.identity.api.TwoFactorService.class);
    private final AccountRemoteDataPurger remoteDataPurger = mock(AccountRemoteDataPurger.class);
    private final ContentPurgeAdjustmentApplier adjustmentApplier = mock(ContentPurgeAdjustmentApplier.class);
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
    private final UserDeletionParticipant participant = mock(UserDeletionParticipant.class);

    @Test
    void remotePurgeRunsBeforeTokenConsumeAndLocalParticipants() {
        AccountDeletionServiceImpl service = service();
        AccountToken token = token();
        User user = user();
        ContentPurgeResult result = new ContentPurgeResult(0, 0, 0, 0,
                List.of(), List.of(), List.of(), List.of(), List.of());
        when(tokenService.findByRaw("raw")).thenReturn(Optional.of(token));
        when(userService.findById(7L)).thenReturn(Optional.of(user));
        when(remoteDataPurger.purge(7L)).thenReturn(result);
        when(tokenService.consume(1L)).thenReturn(true);
        when(userMapper.selectById(7L)).thenReturn(user);
        when(transactionManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));

        AccountDeletionConfirmResponse response = service.confirm("raw");

        assertThat(response.deleted()).isTrue();
        verify(remoteDataPurger).purge(7L);
        verify(tokenService).consume(1L);
        verify(adjustmentApplier).apply(result);
        verify(participant).deleteUserData(7L);
        verify(userMapper, never()).selectReputationForUpdate(7L);
    }

    @Test
    void remoteFailureDoesNotConsumeToken() {
        AccountDeletionServiceImpl service = service();
        when(tokenService.findByRaw("raw")).thenReturn(Optional.of(token()));
        when(userService.findById(7L)).thenReturn(Optional.of(user()));
        when(remoteDataPurger.purge(7L)).thenThrow(new BizException(ErrorCode.INTERNAL_ERROR, "down"));

        assertThatThrownBy(() -> service.confirm("raw")).isInstanceOf(BizException.class);

        verify(tokenService, never()).consume(any());
        verify(participant, never()).deleteUserData(any());
    }

    @Test
    void requestRejectsUnverifiedEmailBeforeIssuingToken() {
        AccountDeletionServiceImpl service = service();
        User user = user();
        user.setEmailVerifiedAt(null);
        when(userMapper.selectByIdForUpdate(7L)).thenReturn(user);
        when(transactionManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));

        assertThatThrownBy(() -> service.request(7L,
                new com.stellarloft.identity.dto.AccountDeletionRequestRequest("password", null)))
                .isInstanceOf(BizException.class)
                .satisfies(ex -> assertThat(((BizException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.EMAIL_NOT_VERIFIED));

        verify(tokenService, never()).issue(anyLong(), any(), any());
        verify(mailClient, never()).sendAccountDeletionConfirmRequired(anyLong(), anyString(),
                anyLong(), anyString(), any(), anyString());
    }

    @Test
    void requestReturnsQueuedOnlyAfterSynchronousEnqueue() {
        AccountDeletionServiceImpl service = service();
        stubRequest();
        when(mailClient.sendAccountDeletionConfirmRequired(anyLong(), anyString(), anyLong(),
                anyString(), any(), anyString())).thenReturn(MailEnqueueResult.queued(9L));

        AccountDeletionRequestResponse response = service.request(7L,
                new com.stellarloft.identity.dto.AccountDeletionRequestRequest("password", null));

        assertThat(response.emailSent()).isFalse();
        assertThat(response.mailStatus()).isEqualTo("QUEUED");
        assertThat(response.canResend()).isFalse();
        verify(mailClient).sendAccountDeletionConfirmRequired(anyLong(), anyString(), anyLong(),
                anyString(), any(), anyString());
    }

    @Test
    void repeatedRequestReportsAlreadyRequestedWithoutSendingMail() {
        AccountDeletionServiceImpl service = service();
        User user = user();
        user.setPasswordHash("hash");
        AccountToken pending = token();
        when(userMapper.selectByIdForUpdate(7L)).thenReturn(user);
        when(transactionManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        when(passwordEncoder.matches("password", "hash")).thenReturn(true);
        when(tokenService.findLatestPending(7L, AccountTokenPurpose.DELETE_ACCOUNT))
                .thenReturn(Optional.of(pending));

        AccountDeletionRequestResponse response = service.request(7L,
                new com.stellarloft.identity.dto.AccountDeletionRequestRequest("password", null));

        assertThat(response.mailStatus()).isEqualTo("ALREADY_REQUESTED");
        assertThat(response.canResend()).isTrue();
        verify(tokenService, never()).issue(anyLong(), any(), any());
        verify(mailClient, never()).sendAccountDeletionConfirmRequired(anyLong(), anyString(),
                anyLong(), anyString(), any(), anyString());
    }

    @Test
    void resendIssuesNewTokenAndReportsRpcFailure() {
        AccountDeletionServiceImpl service = service();
        when(userMapper.selectByIdForUpdate(7L)).thenReturn(user());
        when(transactionManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        when(tokenService.issue(7L, AccountTokenPurpose.DELETE_ACCOUNT, null))
                .thenReturn(new AccountTokenService.IssuedToken("new-raw", 2L, LocalDateTime.now().plusHours(1)));
        when(mailClient.sendAccountDeletionConfirmRequired(anyLong(), anyString(), anyLong(),
                anyString(), any(), anyString())).thenThrow(new BizException(ErrorCode.INTERNAL_ERROR));

        AccountDeletionRequestResponse response = service.resend(7L);

        assertThat(response.mailStatus()).isEqualTo("FAILED");
        assertThat(response.canResend()).isTrue();
        verify(tokenService).issue(7L, AccountTokenPurpose.DELETE_ACCOUNT, null);
    }

    private void stubRequest() {
        User user = user();
        user.setPasswordHash("hash");
        when(userMapper.selectByIdForUpdate(7L)).thenReturn(user);
        when(transactionManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        when(passwordEncoder.matches("password", "hash")).thenReturn(true);
        when(tokenService.findLatestPending(7L, AccountTokenPurpose.DELETE_ACCOUNT)).thenReturn(Optional.empty());
        when(tokenService.issue(7L, AccountTokenPurpose.DELETE_ACCOUNT, null))
                .thenReturn(new AccountTokenService.IssuedToken("raw", 1L, LocalDateTime.now().plusHours(1)));
    }

    private AccountDeletionServiceImpl service() {
        when(participant.order()).thenReturn(10);
        when(participant.name()).thenReturn("participant");
        return new AccountDeletionServiceImpl(userService, userMapper, tokenService, mailClient,
                new MailClientProperties(), passwordEncoder, twoFactorService, List.of(participant),
                remoteDataPurger, adjustmentApplier, transactionManager);
    }

    private static AccountToken token() {
        AccountToken token = new AccountToken();
        token.setId(1L);
        token.setUserId(7L);
        token.setPurpose(AccountTokenPurpose.DELETE_ACCOUNT.name());
        token.setExpiresAt(LocalDateTime.now().plusHours(1));
        return token;
    }

    private static User user() {
        User user = new User();
        user.setId(7L);
        user.setEmail("a@b.com");
        user.setEmailVerifiedAt(LocalDateTime.now().minusDays(1));
        user.setStatus(User.STATUS_ACTIVE);
        return user;
    }
}
