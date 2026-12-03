package com.stellarloft.notification.map;

import com.stellarloft.mail.api.MailCategoryRef;
import com.stellarloft.notification.domain.service.DigestGroup;
import com.stellarloft.notification.domain.service.DigestGroupKey;
import com.stellarloft.notification.entity.Notification;
import com.stellarloft.notification.vo.NotificationResponse;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 申诉结果通知的邮件映射口径（申诉系统）。
 *
 * <p>锁死两件容易漂移的事：
 * <ol>
 *   <li>{@code APPEAL_RESOLVED} 必须归 {@link MailCategoryRef#SECURITY}（否则申诉结果邮件会落到
 *       「无类别」= 不发，用户永远收不到）；</li>
 *   <li>跳转必须是 {@code /appeals/mine}，且分支要排在 {@code postId} 之前——
 *       申诉通知没有 post 维度，落进 {@code /posts/{id}} 会 404。</li>
 * </ol>
 */
class NotificationEmailMapperAppealTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 3, 1, 12, 0);

    private static NotificationResponse notification(String type) {
        return new NotificationResponse(1L, type, "你的申诉已通过", null, null, null,
                null, null, null, null, null, false, NOW);
    }

    @Test
    void appealResolvedMapsToSecurityCategory() {
        assertThat(NotificationEmailMapper.categoryOf(Notification.TYPE_APPEAL_RESOLVED))
                .isEqualTo(MailCategoryRef.SECURITY);
    }

    @Test
    void appealResolvedLinksToMyAppeals() {
        assertThat(NotificationEmailMapper.linkPathOf(notification(Notification.TYPE_APPEAL_RESOLVED)))
                .isEqualTo("/appeals/mine");
    }

    @Test
    void appealDigestGroupAlsoLinksToMyAppeals() {
        DigestGroup group = new DigestGroup(DigestGroupKey.APPEAL, 2, null, "你的申诉已通过",
                null, null, null, null, null, null, null);

        assertThat(NotificationEmailMapper.linkPathOf(group)).isEqualTo("/appeals/mine");
    }

    @Test
    void reportResultStillLinksToMyReports() {
        // 回归：新增 appeal 分支不能把 report 分支挤掉
        assertThat(NotificationEmailMapper.linkPathOf(notification(Notification.TYPE_REPORT_RESULT)))
                .isEqualTo("/reports/mine");
    }

    @Test
    void postNotificationStillLinksToPost() {
        NotificationResponse response = new NotificationResponse(1L, Notification.TYPE_COMMENT_POST,
                "有人评论了你的帖子", null, 77L, 88L, null, null, null, null, null, false, NOW);

        assertThat(NotificationEmailMapper.linkPathOf(response)).isEqualTo("/posts/77#comment-88");
    }
}
