package com.stellarloft.mail.service.impl;

import com.stellarloft.mail.api.MailEnqueueResult;
import com.stellarloft.mail.config.MailProperties;
import com.stellarloft.mail.entity.EmailOutbox;
import com.stellarloft.mail.map.EmailOutboxMapper;
import com.stellarloft.mail.client.IdentityMailUserClient;
import com.stellarloft.mail.map.MailUserView;
import com.stellarloft.mail.support.TestTransactionTemplate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AccountMailServiceImplTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 26, 12, 34, 56);
    private final EmailOutboxMapper outboxMapper = mock(EmailOutboxMapper.class);
    private final IdentityMailUserClient directoryMapper = mock(IdentityMailUserClient.class);
    private final MailProperties properties = new MailProperties();
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-26T04:34:56Z"), ZoneId.of("Asia/Shanghai"));
    private final AccountMailServiceImpl service =
            new AccountMailServiceImpl(outboxMapper, directoryMapper, properties, clock,
                    TestTransactionTemplate.create());

    @BeforeEach
    void setUp() {
        MailUserView user = new MailUserView();
        user.setNickname("User");
        when(directoryMapper.findById(7L)).thenReturn(Optional.of(user));
        doAnswer(invocation -> {
            ((EmailOutbox) invocation.getArgument(0)).setId(99L);
            return 1;
        }).when(outboxMapper).insert(any(EmailOutbox.class));
    }

    @Test
    void returnsRealQueuedResultAndUsesInjectedClock() {
        MailEnqueueResult result = service.sendPasswordReset(
                7L, "a@b.com", 10L, "https://example.test/reset", NOW.plusMinutes(10), "reset:10");

        assertThat(result.status()).isEqualTo("QUEUED");
        assertThat(result.outboxId()).isEqualTo(99L);
        ArgumentCaptor<EmailOutbox> captor = ArgumentCaptor.forClass(EmailOutbox.class);
        verify(outboxMapper).insert(captor.capture());
        assertThat(captor.getValue().getNextAttemptAt()).isEqualTo(NOW);
        assertThat(captor.getValue().getDedupeKey()).isEqualTo("reset:10");
        assertThat(captor.getValue().getTransactional()).isEqualTo(1);
    }

    @Test
    void emptyEmailIsExplicitlySkipped() {
        MailEnqueueResult result = service.sendPasswordChangedNotice(7L, " ", NOW, "notice:1");

        assertThat(result.status()).isEqualTo("SKIPPED");
        assertThat(result.reason()).isEqualTo("EMPTY_EMAIL");
        verify(outboxMapper, never()).insert(any(EmailOutbox.class));
    }

    /**
     * 换绑告警必须发到**旧地址**：旧地址为空时绝不能走 insert() 的目录兜底，
     * 否则「账号被冒用改邮箱」的告警会发到攻击者刚换上的新邮箱，真正被冒用的用户永远收不到。
     */
    @Test
    void emailChangedNoticeWithBlankOldEmailIsSkippedEvenWhenDirectoryHasNewEmail() {
        MailUserView user = new MailUserView();
        user.setNickname("Stellar");
        user.setEmail("new@b.com");
        when(directoryMapper.findById(7L)).thenReturn(Optional.of(user));

        MailEnqueueResult result = service.sendEmailChangedNotice(7L, "  ", "new@b.com", NOW, "email-changed:1");

        assertThat(result.status()).isEqualTo("SKIPPED");
        assertThat(result.reason()).isEqualTo("EMPTY_EMAIL");
        verifyNoInteractions(outboxMapper);
    }

    @Test
    void blankToEmailFallsBackToDirectoryEmailWhenPresent() {
        // 回归：I2 封禁申诉通知固定传 null toEmail，调用方不该因此被 EMPTY_EMAIL 静默丢弃——
        // 只要目录里查得到邮箱（t_user.email），就该用它兜底发信
        MailUserView user = new MailUserView();
        user.setNickname("Stellar");
        user.setEmail("a@b.com");
        when(directoryMapper.findById(7L)).thenReturn(Optional.of(user));

        MailEnqueueResult result = service.sendPasswordChangedNotice(7L, null, NOW, "notice:fallback");

        assertThat(result.status()).isEqualTo("QUEUED");
        ArgumentCaptor<EmailOutbox> captor = ArgumentCaptor.forClass(EmailOutbox.class);
        verify(outboxMapper).insert(captor.capture());
        assertThat(captor.getValue().getToEmail()).isEqualTo("a@b.com");
    }

    @Test
    void explicitToEmailTakesPriorityOverDirectoryEmail() {
        // 显式传入的 toEmail（如用户改邮箱场景的 newEmail）不能被目录里的旧邮箱覆盖
        MailUserView user = new MailUserView();
        user.setNickname("Stellar");
        user.setEmail("{{EMAIL_old}}");
        when(directoryMapper.findById(7L)).thenReturn(Optional.of(user));

        MailEnqueueResult result = service.sendPasswordChangedNotice(
                7L, "{{EMAIL_explicit}}", NOW, "notice:explicit");

        assertThat(result.status()).isEqualTo("QUEUED");
        ArgumentCaptor<EmailOutbox> captor = ArgumentCaptor.forClass(EmailOutbox.class);
        verify(outboxMapper).insert(captor.capture());
        assertThat(captor.getValue().getToEmail()).isEqualTo("{{EMAIL_explicit}}");
    }

    @Test
    void blankToEmailAndNoDirectoryEmailIsStillSkipped() {
        // 目录里也确实没邮箱（手机号/第三方账号）：仍要静默跳过，不能升级成异常
        MailUserView user = new MailUserView();
        user.setNickname("Stellar");
        when(directoryMapper.findById(7L)).thenReturn(Optional.of(user));

        MailEnqueueResult result = service.sendPasswordChangedNotice(7L, null, NOW, "notice:no-email");

        assertThat(result.status()).isEqualTo("SKIPPED");
        assertThat(result.reason()).isEqualTo("EMPTY_EMAIL");
        verify(outboxMapper, never()).insert(any(EmailOutbox.class));
    }

    @Test
    void appealResolvedNoticeWithNullToEmailResolvesDirectoryEmailAndStaysTransactional() {
        // P0 回归：I2 封禁申诉通知固定传 null toEmail（AppealResolvedEvent 无邮箱字段）。
        // 若 insert() 退回到「先判空 toEmail 再查目录」，这里会直接 SKIPPED(EMPTY_EMAIL)，
        // 线上所有封禁申诉结果都会静默丢弃——必须真实落 outbox 且 toEmail 来自 t_user.email。
        MailUserView banned = new MailUserView();
        banned.setNickname("Stellar");
        banned.setEmail("a@b.com");
        when(directoryMapper.findById(7L)).thenReturn(Optional.of(banned));

        MailEnqueueResult result = service.sendAppealResolvedNotice(
                7L, null, true, "账号封禁", "已核实误判，账号已解封", NOW, "APPEAL:88");

        assertThat(result.status()).isEqualTo("QUEUED");
        ArgumentCaptor<EmailOutbox> captor = ArgumentCaptor.forClass(EmailOutbox.class);
        verify(outboxMapper).insert(captor.capture());
        EmailOutbox row = captor.getValue();
        assertThat(row.getToEmail()).isEqualTo("a@b.com");
        assertThat(row.getTemplateCode()).isEqualTo("APPEAL_RESOLVED");
        // 事务性通道：必须 bypass 偏好/退订，否则关过邮件总开关的封禁用户永远收不到申诉结果
        assertThat(row.getTransactional()).isEqualTo(1);
        assertThat(row.getCategory()).isEqualTo("SECURITY");
        assertThat(row.getDedupeKey()).isEqualTo("APPEAL:88");
    }

    @Test
    void duplicateReturnsExistingOutboxId() {
        when(outboxMapper.findIdByDedupeKey("notice:1")).thenReturn(77L);
        org.mockito.Mockito.doThrow(new DuplicateKeyException("duplicate"))
                .when(outboxMapper).insert(any(EmailOutbox.class));

        MailEnqueueResult result = service.sendPasswordChangedNotice(7L, "a@b.com", NOW, "notice:1");

        assertThat(result.status()).isEqualTo("QUEUED");
        assertThat(result.outboxId()).isEqualTo(77L);
    }

    @Test
    void registrationCodeMailHasNoUserRowAndCarriesSixDigitCode() {
        MailEnqueueResult result = service.sendRegistrationCode(
                "a@b.com", "012345", NOW.plusMinutes(10), "register-code:1");

        assertThat(result.status()).isEqualTo("QUEUED");
        ArgumentCaptor<EmailOutbox> captor = ArgumentCaptor.forClass(EmailOutbox.class);
        verify(outboxMapper).insert(captor.capture());
        EmailOutbox row = captor.getValue();
        // 发码时账号还不存在：user_id 必须为空，且不查昵称目录
        assertThat(row.getUserId()).isNull();
        assertThat(row.getCategory()).isEqualTo("SECURITY");
        assertThat(row.getTemplateCode()).isEqualTo("REGISTER_CODE");
        assertThat(row.getTransactional()).isEqualTo(1);
        assertThat(row.getDedupeKey()).isEqualTo("register-code:1");
        assertThat(row.getSubject()).contains("注册验证码");
        assertThat(row.getBodyText()).contains("012345");
        assertThat(row.getUnsubscribeUrl()).isNull();
        verifyNoInteractions(directoryMapper);
    }

    @Test
    void registrationCodeMailSkipsBlankRecipient() {
        MailEnqueueResult result = service.sendRegistrationCode(" ", "012345", NOW.plusMinutes(10), "register-code:2");

        assertThat(result.status()).isEqualTo("SKIPPED");
        assertThat(result.reason()).isEqualTo("EMPTY_EMAIL");
        verify(outboxMapper, never()).insert(any(EmailOutbox.class));
    }

    @Test
    void accountUnbannedNoticeUsesSecurityChannelAndIsNotUnsubscribable() {
        MailEnqueueResult result = service.sendAccountUnbannedNotice(
                7L, "a@b.com", NOW, "unban:7:abc");

        assertThat(result.status()).isEqualTo("QUEUED");
        ArgumentCaptor<EmailOutbox> captor = ArgumentCaptor.forClass(EmailOutbox.class);
        verify(outboxMapper).insert(captor.capture());
        EmailOutbox row = captor.getValue();
        assertThat(row.getTemplateCode()).isEqualTo("ACCOUNT_UNBANNED");
        assertThat(row.getCategory()).isEqualTo("SECURITY");
        // transactional=1：不受邮件偏好总开关与免打扰约束，封禁期用户才能收到
        assertThat(row.getTransactional()).isEqualTo(1);
        assertThat(row.getUserId()).isEqualTo(7L);
        assertThat(row.getDedupeKey()).isEqualTo("unban:7:abc");
        assertThat(row.getSubject()).contains("封禁已到期");
        assertThat(row.getBodyText()).contains("自动恢复");
        assertThat(row.getUnsubscribeUrl()).isNull();
        // 账号安全邮件必须带上「不可退订」口径，避免用户以为需要退订
        assertThat(row.getBodyText()).contains("无法退订");
    }

    @Test
    void accountUnbannedNoticeSkipsDeletedOrUnknownUser() {
        when(directoryMapper.findById(7L)).thenReturn(Optional.empty());

        MailEnqueueResult result = service.sendAccountUnbannedNotice(
                7L, "a@b.com", NOW, "unban:7:gone");

        assertThat(result.status()).isEqualTo("SKIPPED");
        assertThat(result.reason()).isEqualTo("USER_NOT_FOUND");
        verify(outboxMapper, never()).insert(any(EmailOutbox.class));
    }
}
