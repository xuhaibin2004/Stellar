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
import com.stellarloft.identity.service.UserTokenService;
import com.stellarloft.identity.vo.AccountDeletionConfirmInfoResponse;
import com.stellarloft.identity.vo.AccountDeletionConfirmResponse;
import com.stellarloft.identity.vo.AccountDeletionRequestResponse;
import com.stellarloft.mail.api.MailEnqueueResult;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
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
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AccountDeletionServiceImplTest {

    private final UserService userService = mock(UserService.class);
    private final UserMapper userMapper = mock(UserMapper.class);
    private final AccountTokenService tokenService = mock(AccountTokenService.class);
    private final UserTokenService userTokenService = mock(UserTokenService.class);
    private final AccountMailClient mailClient = mock(AccountMailClient.class);
    private final PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
    private final com.stellarloft.identity.api.TwoFactorService twoFactorService =
            mock(com.stellarloft.identity.api.TwoFactorService.class);
    private final AccountRemoteDataPurger remoteDataPurger = mock(AccountRemoteDataPurger.class);
    private final ContentPurgeAdjustmentApplier adjustmentApplier = mock(ContentPurgeAdjustmentApplier.class);
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
    private final UserDeletionParticipant participant = mock(UserDeletionParticipant.class);
    private final com.stellarloft.identity.outbox.UserProjectionOutbox userProjectionOutbox =
            mock(com.stellarloft.identity.outbox.UserProjectionOutbox.class);

    @Test
    void freezeRevokesTokensThenRemotePurgeThenTokenConsumeAndLocalParticipants() {
        AccountDeletionServiceImpl service = service();
        AccountToken token = token();
        User user = user();
        ContentPurgeResult result = purgeResult();
        when(tokenService.findByRaw("raw")).thenReturn(Optional.of(token));
        when(userService.findById(7L)).thenReturn(Optional.of(user));
        when(userMapper.freezeForDeletion(eq(7L), any(), eq(AccountDeletionServiceImpl.DELETION_FREEZE_REASON)))
                .thenReturn(1);
        when(remoteDataPurger.purge(7L)).thenReturn(result);
        when(tokenService.consume(1L)).thenReturn(true);
        when(userMapper.selectById(7L)).thenReturn(user);

        AccountDeletionConfirmResponse response = service.confirm("raw");

        assertThat(response.deleted()).isTrue();
        InOrder order = inOrder(userMapper, userTokenService, remoteDataPurger, tokenService,
                adjustmentApplier, participant);
        // 1) 本地短事务：冻结 + 吊销；2) 事务外清远端；3) 本地收尾
        order.verify(userMapper).freezeForDeletion(eq(7L), any(),
                eq(AccountDeletionServiceImpl.DELETION_FREEZE_REASON));
        order.verify(userTokenService).revokeAllByUserId(7L);
        order.verify(remoteDataPurger).purge(7L);
        order.verify(tokenService).consume(1L);
        order.verify(adjustmentApplier).apply(result);
        order.verify(participant).deleteUserData(7L);
        verify(userMapper, never()).selectReputationForUpdate(7L);
    }

    /**
     * P0-3b 核心回归：远端清理失败时账号必须已冻结 + 令牌已吊销 + token 未消费，
     * 不能留下「数据删了一半但仍然 ACTIVE」的半残活跃账号。
     */
    @Test
    void remoteFailureLeavesAccountFrozenAndTokenUnconsumed() {
        AccountDeletionServiceImpl service = service();
        when(tokenService.findByRaw("raw")).thenReturn(Optional.of(token()));
        when(userService.findById(7L)).thenReturn(Optional.of(user()));
        when(userMapper.freezeForDeletion(eq(7L), any(), anyString())).thenReturn(1);
        when(remoteDataPurger.purge(7L)).thenThrow(new BizException(ErrorCode.INTERNAL_ERROR, "down"));

        assertThatThrownBy(() -> service.confirm("raw")).isInstanceOf(BizException.class);

        verify(userMapper).freezeForDeletion(eq(7L), any(), anyString());
        verify(userTokenService).revokeAllByUserId(7L);
        verify(tokenService, never()).consume(any());
        verify(participant, never()).deleteUserData(any());
        verify(adjustmentApplier, never()).apply(any());
    }

    /** 远端失败后，同一未消费 token 重试必须能从冻结态幂等续跑并最终完成注销 */
    @Test
    void retryWithSameTokenAfterRemoteFailureCompletesDeletion() {
        AccountDeletionServiceImpl service = service();
        User active = user();
        User frozen = frozenUser();
        when(tokenService.findByRaw("raw")).thenReturn(Optional.of(token()));
        when(userService.findById(7L)).thenReturn(Optional.of(active), Optional.of(frozen));
        when(userMapper.freezeForDeletion(eq(7L), any(), anyString())).thenReturn(1);
        when(remoteDataPurger.purge(7L))
                .thenThrow(new BizException(ErrorCode.INTERNAL_ERROR, "down"))
                .thenReturn(purgeResult());
        when(tokenService.consume(1L)).thenReturn(true);
        when(userMapper.selectById(7L)).thenReturn(frozen);

        assertThatThrownBy(() -> service.confirm("raw")).isInstanceOf(BizException.class);
        AccountDeletionConfirmResponse retried = service.confirm("raw");

        assertThat(retried.deleted()).isTrue();
        // 冻结只做一次：重试时账号已带 V54 标记，不再重复冻结
        verify(userMapper, times(1)).freezeForDeletion(eq(7L), any(), anyString());
        verify(userTokenService, times(1)).revokeAllByUserId(7L);
        verify(remoteDataPurger, times(2)).purge(7L);
        verify(tokenService).consume(1L);
        verify(participant).deleteUserData(7L);
    }

    /** 管理员停用的账号（DISABLED 但没有 V54 冻结标记）不得借注销链接清空数据 */
    @Test
    void adminDisabledAccountCannotStartDeletion() {
        AccountDeletionServiceImpl service = service();
        User disabled = user();
        disabled.setStatus(User.STATUS_DISABLED);
        when(tokenService.findByRaw("raw")).thenReturn(Optional.of(token()));
        when(userService.findById(7L)).thenReturn(Optional.of(disabled));

        AccountDeletionConfirmResponse response = service.confirm("raw");

        assertThat(response.deleted()).isFalse();
        assertThat(response.reason()).isEqualTo("INVALID");
        verify(userMapper, never()).freezeForDeletion(any(), any(), anyString());
        verify(remoteDataPurger, never()).purge(any());
        verify(tokenService, never()).consume(any());
    }

    @Test
    void bannedAccountCannotStartDeletion() {
        AccountDeletionServiceImpl service = service();
        User banned = user();
        banned.setStatus(User.STATUS_BANNED);
        when(tokenService.findByRaw("raw")).thenReturn(Optional.of(token()));
        when(userService.findById(7L)).thenReturn(Optional.of(banned));

        assertThat(service.confirm("raw").reason()).isEqualTo("INVALID");
        verify(remoteDataPurger, never()).purge(any());
    }

    /** 并发 confirm：条件更新落空后重读，若已被别的请求冻结则继续清理 */
    @Test
    void concurrentConfirmThatLostTheFreezeRaceContinuesWhenAlreadyFrozen() {
        AccountDeletionServiceImpl service = service();
        when(tokenService.findByRaw("raw")).thenReturn(Optional.of(token()));
        when(userService.findById(7L)).thenReturn(Optional.of(user()), Optional.of(frozenUser()));
        when(userMapper.freezeForDeletion(eq(7L), any(), anyString())).thenReturn(0);
        when(remoteDataPurger.purge(7L)).thenReturn(purgeResult());
        when(tokenService.consume(1L)).thenReturn(false);

        AccountDeletionConfirmResponse response = service.confirm("raw");

        // 另一个请求已消费 token：本次回 USED，但远端清理仍按其幂等契约执行
        assertThat(response.reason()).isEqualTo("USED");
        verify(remoteDataPurger).purge(7L);
        verify(participant, never()).deleteUserData(any());
    }

    @Test
    void confirmInfoStaysValidForFrozenAccountSoUserCanResume() {
        AccountDeletionServiceImpl service = service();
        when(tokenService.findByRaw("raw")).thenReturn(Optional.of(token()));
        when(userService.findById(7L)).thenReturn(Optional.of(frozenUser()));

        AccountDeletionConfirmInfoResponse info = service.confirmInfo("raw");

        assertThat(info.valid()).isTrue();
        assertThat(info.reason()).isNull();
    }

    @Test
    void confirmInfoRejectsAdminDisabledAccount() {
        AccountDeletionServiceImpl service = service();
        User disabled = user();
        disabled.setStatus(User.STATUS_DISABLED);
        when(tokenService.findByRaw("raw")).thenReturn(Optional.of(token()));
        when(userService.findById(7L)).thenReturn(Optional.of(disabled));

        assertThat(service.confirmInfo("raw").valid()).isFalse();
    }

    @Test
    void requestRejectsUnverifiedEmailBeforeIssuingToken() {
        AccountDeletionServiceImpl service = service();
        User user = user();
        user.setEmailVerifiedAt(null);
        when(userService.findById(7L)).thenReturn(Optional.of(user));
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
        when(userService.findById(7L)).thenReturn(Optional.of(user));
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
        when(userService.findById(7L)).thenReturn(Optional.of(user));
        when(userMapper.selectByIdForUpdate(7L)).thenReturn(user);
        when(transactionManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        when(passwordEncoder.matches("password", "hash")).thenReturn(true);
        when(tokenService.findLatestPending(7L, AccountTokenPurpose.DELETE_ACCOUNT)).thenReturn(Optional.empty());
        when(tokenService.issue(7L, AccountTokenPurpose.DELETE_ACCOUNT, null))
                .thenReturn(new AccountTokenService.IssuedToken("raw", 1L, LocalDateTime.now().plusHours(1)));
    }

    @Test
    void wrongPasswordDoesNotLockTheUser() {
        var service = service();
        User user = user();
        user.setPasswordHash("hash");
        when(userService.findById(7L)).thenReturn(Optional.of(user));
        assertThatThrownBy(() -> service.request(7L,
                new com.stellarloft.identity.dto.AccountDeletionRequestRequest("wrong", null)))
                .isInstanceOf(BizException.class);
        verify(userMapper, never()).selectByIdForUpdate(7L);
    }

    @Test
    void passwordChangedAfterVerificationPreventsTokenIssue() {
        var service = service();
        stubRequest();
        User changed = user();
        changed.setPasswordHash("changed");
        when(userMapper.selectByIdForUpdate(7L)).thenReturn(changed);
        assertThatThrownBy(() -> service.request(7L,
                new com.stellarloft.identity.dto.AccountDeletionRequestRequest("password", null)))
                .isInstanceOfSatisfying(BizException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));
        var order = inOrder(passwordEncoder, userMapper);
        order.verify(passwordEncoder).matches("password", "hash");
        order.verify(userMapper).selectByIdForUpdate(7L);
        verify(tokenService, never()).issue(anyLong(), any(), any());
    }

    private AccountDeletionServiceImpl service() {
        when(participant.order()).thenReturn(10);
        when(participant.name()).thenReturn("participant");
        when(transactionManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        return new AccountDeletionServiceImpl(userService, userMapper, tokenService, userTokenService,
                mailClient, new MailClientProperties(), passwordEncoder, twoFactorService,
                List.of(participant), remoteDataPurger, adjustmentApplier, transactionManager,
                userProjectionOutbox);
    }

    private static ContentPurgeResult purgeResult() {
        return new ContentPurgeResult(0, 0, 0, 0,
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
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
        user.setEmail("user@example.com");
        user.setEmailVerifiedAt(LocalDateTime.now().minusDays(1));
        user.setStatus(User.STATUS_ACTIVE);
        return user;
    }

    /** 已进入注销冻结态（V54 标记非空）：远端清理失败后重试时的账号形态 */
    private static User frozenUser() {
        User user = user();
        user.setStatus(User.STATUS_DISABLED);
        user.setDeletionFrozenAt(LocalDateTime.now().minusMinutes(5));
        user.setPunishReason(AccountDeletionServiceImpl.DELETION_FREEZE_REASON);
        return user;
    }
}
