package com.stellarloft.mail.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.BizException;
import com.stellarloft.mail.api.AccountNoticeMailRequest;
import com.stellarloft.mail.api.AccountTokenMailRequest;
import com.stellarloft.mail.api.InternalDigestMailTriggerRequest;
import com.stellarloft.mail.api.MailEnqueueResult;
import com.stellarloft.mail.api.RegistrationCodeMailRequest;
import com.stellarloft.mail.dto.DigestMailTrigger;
import com.stellarloft.mail.service.AccountMailService;
import com.stellarloft.mail.service.EmailNotificationService;
import com.stellarloft.mail.service.EmailSuppressionService;
import com.stellarloft.mail.service.MailAccountCleanupService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class InternalMailControllerTest {

    private final AccountMailService accountMailService = mock(AccountMailService.class);
    private final EmailNotificationService emailNotificationService = mock(EmailNotificationService.class);
    private final InternalMailController controller = new InternalMailController(accountMailService,
            emailNotificationService, mock(MailAccountCleanupService.class),
            mock(EmailSuppressionService.class));
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 26, 12, 0);

    @Test
    void tokenEndpointPassesDedupeKeyAndReturnsEnqueueResult() {
        AccountTokenMailRequest request = new AccountTokenMailRequest(
                "RESET_PASSWORD", 7L, "a@b.com", 10L, "https://example.test/reset", NOW, "reset:10");
        when(accountMailService.sendPasswordReset(7L, "a@b.com", 10L,
                "https://example.test/reset", NOW, "reset:10"))
                .thenReturn(MailEnqueueResult.queued(99L));

        ApiResponse<MailEnqueueResult> response = controller.sendAccountToken(request);

        assertThat(response.data().outboxId()).isEqualTo(99L);
        verify(accountMailService).sendPasswordReset(7L, "a@b.com", 10L,
                "https://example.test/reset", NOW, "reset:10");
    }

    @Test
    void noticeEndpointPassesDedupeKeyAndReturnsSkippedResult() {
        AccountNoticeMailRequest request = new AccountNoticeMailRequest(
                "PASSWORD_CHANGED", 7L, " ", null, NOW, "password:1");
        when(accountMailService.sendPasswordChangedNotice(7L, " ", NOW, "password:1"))
                .thenReturn(MailEnqueueResult.skipped("EMPTY_EMAIL"));

        ApiResponse<MailEnqueueResult> response = controller.sendAccountNotice(request);

        assertThat(response.data().status()).isEqualTo("SKIPPED");
        assertThat(response.data().reason()).isEqualTo("EMPTY_EMAIL");
        verify(accountMailService).sendPasswordChangedNotice(7L, " ", NOW, "password:1");
    }

    @Test
    void registrationCodeEndpointTrimsRecipientAndDelegates() {
        RegistrationCodeMailRequest request = new RegistrationCodeMailRequest(
                "  a@b.com ", "012345", NOW, "register-code:1");
        when(accountMailService.sendRegistrationCode("a@b.com", "012345", NOW, "register-code:1"))
                .thenReturn(MailEnqueueResult.queued(5L));

        ApiResponse<MailEnqueueResult> response = controller.sendRegistrationCode(request);

        assertThat(response.data().outboxId()).isEqualTo(5L);
        verify(accountMailService).sendRegistrationCode("a@b.com", "012345", NOW, "register-code:1");
    }

    @Test
    void registrationCodeEndpointRejectsMalformedPayloadWithoutCallingService() {
        // 契约 DTO 无注解，端点必须自己拦住缺字段与格式错误
        assertThatThrownBy(() -> controller.sendRegistrationCode(
                new RegistrationCodeMailRequest(" ", "012345", NOW, "k")))
                .isInstanceOf(BizException.class);
        assertThatThrownBy(() -> controller.sendRegistrationCode(
                new RegistrationCodeMailRequest("a@b.com", "12345", NOW, "k")))
                .isInstanceOf(BizException.class);
        assertThatThrownBy(() -> controller.sendRegistrationCode(
                new RegistrationCodeMailRequest("a@b.com", "012345", null, "k")))
                .isInstanceOf(BizException.class);
        assertThatThrownBy(() -> controller.sendRegistrationCode(
                new RegistrationCodeMailRequest("a@b.com", "012345", NOW, " ")))
                .isInstanceOf(BizException.class);

        verifyNoInteractions(accountMailService);
    }

    @Test
    void accountUnbannedNoticeIsRoutedToTheDedicatedTemplate() {
        AccountNoticeMailRequest request = new AccountNoticeMailRequest(
                "ACCOUNT_UNBANNED", 7L, "a@b.com", null, NOW, "unban:7:abc");
        when(accountMailService.sendAccountUnbannedNotice(7L, "a@b.com", NOW, "unban:7:abc"))
                .thenReturn(MailEnqueueResult.queued(31L));

        ApiResponse<MailEnqueueResult> response = controller.sendAccountNotice(request);

        assertThat(response.data().outboxId()).isEqualTo(31L);
        verify(accountMailService).sendAccountUnbannedNotice(7L, "a@b.com", NOW, "unban:7:abc");
        // 不能被误路由到其它账号通知模板（否则解封邮件里会写「密码已更改」之类的内容）
        verify(accountMailService, never()).sendPasswordChangedNotice(any(), any(), any(), any());
    }

    @Test
    void unknownAccountNoticeTypeIsRejected() {
        assertThatThrownBy(() -> controller.sendAccountNotice(
                new AccountNoticeMailRequest("NOPE", 7L, "a@b.com", null, NOW, "k")))
                .isInstanceOf(BizException.class);

        verifyNoInteractions(accountMailService);
    }

    @Test
    void digestEndpointPassesGroupLinkPathsThroughToService() {
        InternalDigestMailTriggerRequest request = new InternalDigestMailTriggerRequest(
                7L, 12L, 34L, "每日", NOW.minusDays(1), NOW, 7, 4, 3,
                List.of(new InternalDigestMailTriggerRequest.GroupItem(
                                "评论与回复", 3, "有人评论了你的回答", "/questions/22?answerComment=44#answer-33"),
                        new InternalDigestMailTriggerRequest.GroupItem("举报结果", 1, null, "/reports/mine")));

        ApiResponse<Void> response = controller.enqueueDigest(request);

        assertThat(response.code()).isZero();
        ArgumentCaptor<DigestMailTrigger> captor = ArgumentCaptor.forClass(DigestMailTrigger.class);
        verify(emailNotificationService).enqueueDigest(captor.capture());
        DigestMailTrigger trigger = captor.getValue();
        assertThat(trigger.digestId()).isEqualTo(12L);
        assertThat(trigger.groups()).hasSize(2);
        assertThat(trigger.groups().get(0).label()).isEqualTo("评论与回复");
        assertThat(trigger.groups().get(0).linkPath()).isEqualTo("/questions/22?answerComment=44#answer-33");
        assertThat(trigger.groups().get(1).sampleContent()).isNull();
        assertThat(trigger.groups().get(1).linkPath()).isEqualTo("/reports/mine");
    }
}
