package com.stellarloft.notification.map;

import com.stellarloft.notification.domain.service.DigestGroup;
import com.stellarloft.notification.domain.service.DigestGroupKey;
import com.stellarloft.notification.entity.Notification;
import com.stellarloft.notification.entity.NotificationDigestItem;
import com.stellarloft.notification.vo.NotificationResponse;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 通知 / 摘要分组 → 站内跳转路径的防腐层口径测试。
 *
 * <p>重点锁死三类容易漂移的细节：{@code ?query} 必须在 {@code #hash} 之前、
 * 问题评论不挂 {@code #answer-} 锚点、摘要分组（只有 groupKey + 6 个 ID）按同名规则降级推断。
 */
class NotificationEmailMapperTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 26, 10, 0);

    // ===== 单条通知口径（原有行为回归） =====

    @Test
    void questionCommentWinsOverAnswerAnchorAndNeverCarriesAnswerHash() {
        NotificationResponse response = notification(Notification.TYPE_COMMENT_QUESTION,
                null, null, null, 22L, 33L, null, 55L);
        assertThat(NotificationEmailMapper.linkPathOf(response))
                .isEqualTo("/questions/22?questionComment=55")
                .doesNotContain("#answer-");
    }

    @Test
    void answerCommentCarriesQueryBeforeHash() {
        NotificationResponse response = notification(Notification.TYPE_ANSWER_COMMENT,
                null, null, null, 22L, 33L, 44L, null);
        assertThat(NotificationEmailMapper.linkPathOf(response))
                .isEqualTo("/questions/22?answerComment=44#answer-33");
    }

    @Test
    void answerCommentWithoutAnswerIdStillLocatesComment() {
        NotificationResponse response = notification(Notification.TYPE_REPLY_ANSWER_COMMENT,
                null, null, null, 22L, null, 44L, null);
        assertThat(NotificationEmailMapper.linkPathOf(response))
                .isEqualTo("/questions/22?answerComment=44");
    }

    @Test
    void answerOnlyNotificationJumpsToAnswerAnchor() {
        NotificationResponse response = notification(Notification.TYPE_ANSWER_QUESTION,
                null, null, null, 22L, 33L, null, null);
        assertThat(NotificationEmailMapper.linkPathOf(response)).isEqualTo("/questions/22#answer-33");
    }

    @Test
    void questionOnlyNotificationJumpsToQuestion() {
        NotificationResponse response = notification(Notification.TYPE_COMMENT_QUESTION,
                null, null, null, 22L, null, null, null);
        assertThat(NotificationEmailMapper.linkPathOf(response)).isEqualTo("/questions/22");
    }

    @Test
    void followNotificationJumpsToActorProfile() {
        NotificationResponse response = notification(Notification.TYPE_FOLLOW_USER, 7L, null, null,
                null, null, null, null);
        assertThat(NotificationEmailMapper.linkPathOf(response)).isEqualTo("/users/7");
    }

    @Test
    void followWithoutActorFallsThroughToPostBranch() {
        NotificationResponse response = notification(Notification.TYPE_FOLLOW_USER, null, 8L, null,
                null, null, null, null);
        assertThat(NotificationEmailMapper.linkPathOf(response)).isEqualTo("/posts/8");
    }

    @Test
    void reportResultAlwaysGoesToMyReports() {
        NotificationResponse response = notification(Notification.TYPE_REPORT_RESULT, 7L, 8L, 9L,
                null, null, null, null);
        assertThat(NotificationEmailMapper.linkPathOf(response)).isEqualTo("/reports/mine");
    }

    @Test
    void postCommentNotificationCarriesCommentAnchor() {
        NotificationResponse withComment = notification(Notification.TYPE_REPLY_COMMENT, null, 8L, 9L,
                null, null, null, null);
        NotificationResponse postOnly = notification(Notification.TYPE_COMMENT_POST, null, 8L, null,
                null, null, null, null);
        assertThat(NotificationEmailMapper.linkPathOf(withComment)).isEqualTo("/posts/8#comment-9");
        assertThat(NotificationEmailMapper.linkPathOf(postOnly)).isEqualTo("/posts/8");
    }

    @Test
    void nullNotificationAndUnknownTypeFallBackToNotifications() {
        assertThat(NotificationEmailMapper.linkPathOf((NotificationResponse) null)).isEqualTo("/notifications");
        NotificationResponse response = notification(Notification.TYPE_BADGE_EARNED, 7L, null, null,
                null, null, null, null);
        assertThat(NotificationEmailMapper.linkPathOf(response)).isEqualTo("/notifications");
    }

    // ===== 摘要分组口径（linkPathOf(DigestGroup)） =====

    @Test
    void digestCommentGroupWithAnswerCommentIdsResolvesQuestionAnswerCommentPath() {
        DigestGroup group = digestGroup(DigestGroupKey.COMMENT, 9L, 22L, 33L, 44L, null, null, null);
        assertThat(NotificationEmailMapper.linkPathOf(group))
                .isEqualTo("/questions/22?answerComment=44#answer-33");
    }

    @Test
    void digestCommentGroupWithQuestionCommentIdsResolvesQuestionCommentPath() {
        DigestGroup group = digestGroup(DigestGroupKey.COMMENT, 9L, 22L, null, null, 55L, null, null);
        assertThat(NotificationEmailMapper.linkPathOf(group))
                .isEqualTo("/questions/22?questionComment=55")
                .doesNotContain("#answer-");
    }

    @Test
    void digestFollowGroupUsesActorId() {
        DigestGroup group = digestGroup(DigestGroupKey.FOLLOW, 9L, null, null, null, null, null, null);
        assertThat(NotificationEmailMapper.linkPathOf(group)).isEqualTo("/users/9");
    }

    @Test
    void digestReportGroupGoesToMyReports() {
        DigestGroup group = digestGroup(DigestGroupKey.REPORT, null, null, null, null, null, null, null);
        assertThat(NotificationEmailMapper.linkPathOf(group)).isEqualTo("/reports/mine");
    }

    @Test
    void digestInteractionGroupResolvesPostTarget() {
        DigestGroup group = digestGroup(DigestGroupKey.INTERACTION, null, null, null, null, null, 8L, 9L);
        assertThat(NotificationEmailMapper.linkPathOf(group)).isEqualTo("/posts/8#comment-9");
    }

    @Test
    void digestGroupWithoutAnyIdsFallsBackToNotifications() {
        DigestGroup group = digestGroup(DigestGroupKey.REVIEW, null, null, null, null, null, null, null);
        assertThat(NotificationEmailMapper.linkPathOf(group)).isEqualTo("/notifications");
        assertThat(NotificationEmailMapper.linkPathOf((DigestGroup) null)).isEqualTo("/notifications");
    }

    // ===== 站内摘要快照口径（linkPathOf(NotificationDigestItem)） =====

    @Test
    void digestItemResolvesByGroupKeyStringAndIds() {
        assertThat(NotificationEmailMapper.linkPathOf(digestItem("MENTION", 22L, 33L, 44L, null)))
                .isEqualTo("/questions/22?answerComment=44#answer-33");
        assertThat(NotificationEmailMapper.linkPathOf(digestItem("REPORT", null, null, null, null)))
                .isEqualTo("/reports/mine");
        assertThat(NotificationEmailMapper.linkPathOf(digestItem("COMMENT", 22L, null, null, 55L)))
                .isEqualTo("/questions/22?questionComment=55");
    }

    @Test
    void legacyDigestItemWithoutIdsDegradesGracefully() {
        assertThat(NotificationEmailMapper.linkPathOf(digestItem("BADGE", null, null, null, null)))
                .isEqualTo("/notifications");
        assertThat(NotificationEmailMapper.linkPathOf((NotificationDigestItem) null)).isEqualTo("/notifications");
    }

    // ===== 夹具 =====

    private static NotificationResponse notification(String type, Long actorId, Long postId, Long commentId,
                                                     Long questionId, Long answerId, Long answerCommentId,
                                                     Long questionCommentId) {
        NotificationResponse.Actor actor = actorId == null ? null
                : new NotificationResponse.Actor(actorId, "昵称", null);
        return new NotificationResponse(1L, type, "内容", actor, postId, commentId,
                questionId, answerId, answerCommentId, questionCommentId, null, false, NOW);
    }

    private static DigestGroup digestGroup(DigestGroupKey key, Long actorId, Long questionId, Long answerId,
                                           Long answerCommentId, Long questionCommentId, Long postId,
                                           Long commentId) {
        return new DigestGroup(key, 3, actorId, "样本内容", postId, commentId,
                questionId, answerId, answerCommentId, questionCommentId, NOW);
    }

    private static NotificationDigestItem digestItem(String groupKey, Long questionId, Long answerId,
                                                     Long answerCommentId, Long questionCommentId) {
        NotificationDigestItem item = new NotificationDigestItem();
        item.setGroupKey(groupKey);
        item.setItemCount(3);
        item.setSampleContent("样本内容");
        item.setQuestionId(questionId);
        item.setAnswerId(answerId);
        item.setAnswerCommentId(answerCommentId);
        item.setQuestionCommentId(questionCommentId);
        return item;
    }
}
