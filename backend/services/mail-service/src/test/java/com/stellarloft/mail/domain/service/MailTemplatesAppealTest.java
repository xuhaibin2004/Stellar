package com.stellarloft.mail.domain.service;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 封禁申诉结果邮件模板（{@code APPEAL_RESOLVED}）渲染测试。
 *
 * <p>重点锁死三件事：
 * <ol>
 *   <li>通过文案必须明确「已恢复、可正常登录」，不能只写「申诉通过」让用户猜；</li>
 *   <li>{@code handleNote} 是版主自由文本，进 HTML 前必须转义（防注入）；</li>
 *   <li>走账号安全通道：不得出现可点击的退订链接（封禁用户无法登录取消订阅，
 *       给了退订入口等于让安全邮件被静音）。</li>
 * </ol>
 */
class MailTemplatesAppealTest {

    private static final String SETTINGS_URL = "http://localhost:5173/settings/email";
    private static final LocalDateTime RESOLVED_AT = LocalDateTime.of(2026, 12, 3, 20, 0);

    @Test
    void approvedMailTellsUserAccountIsRestored() {
        MailTemplates.RenderedMail mail = MailTemplates.appealResolved(
                "小星", true, "账号封禁", null, RESOLVED_AT, SETTINGS_URL);

        assertThat(mail.subject()).contains("申诉已通过");
        assertThat(mail.text())
                .contains("「账号封禁」")
                .contains("2026-12-03 20:00")
                .contains("账号相关状态已恢复，现可正常登录使用");
        assertThat(mail.html()).contains("账号相关状态已恢复");
    }

    @Test
    void rejectedMailRendersReasonIntoTextAndHtml() {
        MailTemplates.RenderedMail mail = MailTemplates.appealResolved(
                "小星", false, "账号封禁", "发布广告内容", RESOLVED_AT, SETTINGS_URL);

        assertThat(mail.subject()).contains("申诉未通过");
        assertThat(mail.text()).contains("未通过审核").contains("原因：发布广告内容");
        assertThat(mail.html()).contains("原因：发布广告内容");
    }

    @Test
    void rejectedMailEscapesHandleNoteBeforeWritingHtml() {
        String payload = "<script>alert('x')</script><img src=x onerror=alert(1)>";
        MailTemplates.RenderedMail mail = MailTemplates.appealResolved(
                "小星", false, "账号封禁", payload, RESOLVED_AT, SETTINGS_URL);

        assertThat(mail.html()).doesNotContain("<script>").doesNotContain("<img src=x");
        assertThat(mail.html()).contains("&lt;script&gt;");
    }

    @Test
    void blankHandleNoteDoesNotRenderDanglingReasonPrefix() {
        MailTemplates.RenderedMail mail = MailTemplates.appealResolved(
                "小星", false, "账号封禁", "   ", RESOLVED_AT, SETTINGS_URL);

        assertThat(mail.text()).doesNotContain("原因：");
        assertThat(mail.html()).doesNotContain("原因：");
    }

    @Test
    void blankLabelAndNicknameFallBackInsteadOfRenderingNull() {
        MailTemplates.RenderedMail mail = MailTemplates.appealResolved(
                null, true, "  ", null, RESOLVED_AT, SETTINGS_URL);

        assertThat(mail.text()).contains("「账号处罚」");
        assertThat(mail.text()).doesNotContain("null");
        assertThat(mail.html()).doesNotContain("null");
    }

    /** 账号安全通道不可退订：正文可以解释「无法退订」，但绝不能给出退订链接 */
    @Test
    void securityMailHasNoActionableUnsubscribeLink() {
        MailTemplates.RenderedMail mail = MailTemplates.appealResolved(
                "小星", false, "账号封禁", "违规", RESOLVED_AT, SETTINGS_URL);

        assertThat(mail.html()).doesNotContain(">退订</a>").doesNotContain("/unsubscribe");
        assertThat(mail.text()).doesNotContain("退订：http");
        assertThat(mail.text()).contains("无法退订");
    }
}
