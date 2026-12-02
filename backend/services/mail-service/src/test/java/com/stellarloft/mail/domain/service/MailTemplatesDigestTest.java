package com.stellarloft.mail.domain.service;

import com.stellarloft.mail.dto.DigestMailGroup;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 摘要邮件模板的分组直达链接与安全渲染测试。
 *
 * <p>重点锁死：{@code ?questionComment=} / {@code ?answerComment=#answer-} 完整 URL 进 HTML 与纯文本、
 * 用户产物一律 HtmlUtils 转义、非法 linkPath（非 / 开头相对路径）不渲染链接。
 */
class MailTemplatesDigestTest {

    private static final String BASE_URL = "http://localhost:5173";
    private static final LocalDateTime PERIOD_START = LocalDateTime.of(2026, 11, 26, 0, 0);
    private static final LocalDateTime PERIOD_END = LocalDateTime.of(2026, 11, 27, 0, 0);

    @Test
    void rendersPerGroupDirectLinksIntoHtmlAndText() {
        MailTemplates.RenderedMail mail = MailTemplates.digest("小星", "每日", PERIOD_START, PERIOD_END,
                7, 4, 4, List.of(
                        new DigestMailGroup("评论与回复", 3, "有人评论了你的回答", "/questions/22?answerComment=44#answer-33"),
                        new DigestMailGroup("点赞与收藏", 2, "赞了你的问题评论", "/questions/22?questionComment=55"),
                        new DigestMailGroup("举报结果", 1, null, "/reports/mine"),
                        new DigestMailGroup("关注", 1, "关注了你", null)),
                BASE_URL + "/notifications/digests/12",
                BASE_URL + "/unsubscribe?token=t", BASE_URL + "/settings/email", BASE_URL);

        // HTML：样本变为直达锚点；无样本分组渲染「查看详情」
        assertThat(mail.html()).contains("href=\"" + BASE_URL + "/questions/22?answerComment=44#answer-33\"");
        assertThat(mail.html()).contains("href=\"" + BASE_URL + "/questions/22?questionComment=55\"");
        assertThat(mail.html()).contains("href=\"" + BASE_URL + "/reports/mine\"");
        assertThat(mail.html()).contains("查看详情");
        // 无链接分组保持纯文本展示
        assertThat(mail.html()).contains("关注</strong> 1：关注了你");
        // 纯文本：样本行尾追加直达 URL
        assertThat(mail.text()).contains("直达：" + BASE_URL + "/questions/22?answerComment=44#answer-33");
        assertThat(mail.text()).contains("直达：" + BASE_URL + "/questions/22?questionComment=55");
        assertThat(mail.text()).contains("· 举报结果 1 直达：" + BASE_URL + "/reports/mine");
        assertThat(mail.text()).contains("· 关注 1：关注了你");
    }

    @Test
    void escapesUserProducedSampleEvenInsideAnchor() {
        MailTemplates.RenderedMail mail = MailTemplates.digest("小星", "每日", PERIOD_START, PERIOD_END,
                1, 1, 1, List.of(
                        new DigestMailGroup("评论与回复", 1, "<script>alert(1)</script>", "/posts/8#comment-9")),
                BASE_URL + "/notifications/digests/12",
                BASE_URL + "/unsubscribe?token=t", BASE_URL + "/settings/email", BASE_URL);

        assertThat(mail.html()).doesNotContain("<script>");
        assertThat(mail.html()).contains("&lt;script&gt;alert(1)&lt;/script&gt;");
        assertThat(mail.html()).contains("href=\"" + BASE_URL + "/posts/8#comment-9\"");
    }

    @Test
    void collapsesCrlfAndTruncatesOverlongSample() {
        MailTemplates.RenderedMail mail = MailTemplates.digest("小星", "每日", PERIOD_START, PERIOD_END,
                1, 1, 1, List.of(
                        new DigestMailGroup("评论与回复", 1, "第一行\r\n第二行", null),
                        new DigestMailGroup("问答", 1, "字".repeat(100), "/questions/22")),
                BASE_URL + "/notifications/digests/12",
                BASE_URL + "/unsubscribe?token=t", BASE_URL + "/settings/email", BASE_URL);

        assertThat(mail.text()).contains("第一行 第二行");
        assertThat(mail.text()).doesNotContain("\r");
        assertThat(mail.text()).contains("…");
        assertThat(mail.text()).doesNotContain("字".repeat(100));
    }

    @Test
    void rejectsNonRelativeLinkPaths() {
        List<DigestMailGroup> groups = List.of(
                new DigestMailGroup("评论与回复", 1, "有人评论了你", "javascript:alert(1)"),
                new DigestMailGroup("点赞与收藏", 1, "赞了你的帖子", "https://evil.com/x"),
                new DigestMailGroup("问答", 1, "回答了你", "//evil.com/x"),
                new DigestMailGroup("关注", 1, "关注了你", "   "));
        MailTemplates.RenderedMail mail = MailTemplates.digest("小星", "每日", PERIOD_START, PERIOD_END,
                4, 1, 4, groups,
                BASE_URL + "/notifications/digests/12",
                BASE_URL + "/unsubscribe?token=t", BASE_URL + "/settings/email", BASE_URL);

        assertThat(mail.html()).doesNotContain("javascript:");
        assertThat(mail.html()).doesNotContain("evil.com");
        // 非法路径回退为纯文本样本，正文信息不丢
        assertThat(mail.html()).contains("有人评论了你").contains("赞了你的帖子")
                .contains("回答了你").contains("关注了你");
        assertThat(mail.text()).doesNotContain("javascript:").doesNotContain("evil.com");
    }

    @Test
    void legacySignatureKeepsRenderingWithoutGroupLinks() {
        MailTemplates.RenderedMail mail = MailTemplates.digest("小星", "每日", PERIOD_START, PERIOD_END,
                2, 1, 2, List.of(
                        new DigestMailGroup("评论与回复", 1, "有人评论了你的回答", "/questions/22?answerComment=44#answer-33"),
                        new DigestMailGroup("关注", 1, "关注了你", null)),
                BASE_URL + "/notifications/digests/12",
                BASE_URL + "/unsubscribe?token=t", BASE_URL + "/settings/email");

        assertThat(mail.html()).doesNotContain("/questions/22?answerComment=44");
        assertThat(mail.html()).contains("有人评论了你的回答");
        assertThat(mail.text()).contains("· 评论与回复 1：有人评论了你的回答");
        assertThat(mail.text()).doesNotContain("直达：");
    }
}
