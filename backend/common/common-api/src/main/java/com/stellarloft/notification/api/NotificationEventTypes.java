package com.stellarloft.notification.api;

import com.stellarloft.content.event.AnswerAcceptedEvent;
import com.stellarloft.content.event.AnswerCommentCreatedEvent;
import com.stellarloft.content.event.AnswerCommentVotedEvent;
import com.stellarloft.content.event.AnswerCreatedEvent;
import com.stellarloft.content.event.AnswerVotedEvent;
import com.stellarloft.content.event.CommentCreatedEvent;
import com.stellarloft.content.event.CommentVotedEvent;
import com.stellarloft.content.event.MentionEvent;
import com.stellarloft.content.event.PostFavoritedEvent;
import com.stellarloft.content.event.PostLikedEvent;
import com.stellarloft.content.event.QuestionCommentCreatedEvent;
import com.stellarloft.content.event.QuestionCommentVotedEvent;
import com.stellarloft.governance.event.AccountPunishedEvent;
import com.stellarloft.governance.event.AnnouncementPopupEvent;
import com.stellarloft.governance.event.AppealResolvedEvent;
import com.stellarloft.governance.event.ContentModeratedEvent;
import com.stellarloft.governance.event.ContentReviewedEvent;
import com.stellarloft.governance.event.ReportResolvedEvent;
import com.stellarloft.identity.event.AccountPunishmentLiftedEvent;
import com.stellarloft.identity.event.BadgeAwardedEvent;
import com.stellarloft.identity.event.UserBlockedEvent;
import com.stellarloft.identity.event.UserFollowedEvent;

import java.util.Map;
import java.util.Objects;

/**
 * 通知事件类型常量与「信封 type → 事件 record 类」的映射表。
 *
 * <p>生产方（content / identity / governance 转发器）用常量打标；消费方（notification 的
 * internal 端点）用 {@link #eventClassOf(String)} 反序列化载荷。事件类即契约本体：
 * 都在 common-api，字段两端一致，新增事件类型时在此登记一行即可。
 */
public final class NotificationEventTypes {

    public static final String COMMENT_CREATED = "COMMENT_CREATED";
    public static final String POST_LIKED = "POST_LIKED";
    public static final String POST_FAVORITED = "POST_FAVORITED";
    public static final String ANSWER_CREATED = "ANSWER_CREATED";
    public static final String ANSWER_ACCEPTED = "ANSWER_ACCEPTED";
    public static final String COMMENT_VOTED = "COMMENT_VOTED";
    public static final String ANSWER_VOTED = "ANSWER_VOTED";
    public static final String ANSWER_COMMENT_CREATED = "ANSWER_COMMENT_CREATED";
    public static final String ANSWER_COMMENT_VOTED = "ANSWER_COMMENT_VOTED";
    public static final String QUESTION_COMMENT_CREATED = "QUESTION_COMMENT_CREATED";
    public static final String QUESTION_COMMENT_VOTED = "QUESTION_COMMENT_VOTED";
    public static final String MENTION = "MENTION";
    public static final String USER_FOLLOWED = "USER_FOLLOWED";
    public static final String BADGE_AWARDED = "BADGE_AWARDED";
    public static final String CONTENT_REVIEWED = "CONTENT_REVIEWED";
    public static final String CONTENT_MODERATED = "CONTENT_MODERATED";
    public static final String REPORT_RESOLVED = "REPORT_RESOLVED";
    public static final String ACCOUNT_PUNISHED = "ACCOUNT_PUNISHED";

    /** 到期自动解封（16 字符 ≤ t_notification.type VARCHAR(24)） */
    public static final String ACCOUNT_UNBANNED = "ACCOUNT_UNBANNED";

    /** 到期自动解禁（15 字符 ≤ t_notification.type VARCHAR(24)） */
    public static final String ACCOUNT_UNMUTED = "ACCOUNT_UNMUTED";

    /** 拉黑成功：通知侧异步清理双方历史未读社交通知并刷新未读角标 */
    public static final String USER_BLOCKED = "USER_BLOCKED";

    /** 重要公告强制弹窗：不写 t_notification，经 Redis Pub/Sub 全站 SSE 广播 announcement_popup 帧 */
    public static final String ANNOUNCEMENT_POPUP = "ANNOUNCEMENT_POPUP";

    /** 申诉审理完成（通过/驳回）：15 字符 ≤ t_notification.type VARCHAR(24)，免拉黑过滤，与治理类通知同口径 */
    public static final String APPEAL_RESOLVED = "APPEAL_RESOLVED";

    /** 信封 type → 事件 record 类；分发端按它反序列化 */
    private static final Map<String, Class<?>> TYPES = Map.ofEntries(
            Map.entry(COMMENT_CREATED, CommentCreatedEvent.class),
            Map.entry(POST_LIKED, PostLikedEvent.class),
            Map.entry(POST_FAVORITED, PostFavoritedEvent.class),
            Map.entry(ANSWER_CREATED, AnswerCreatedEvent.class),
            Map.entry(ANSWER_ACCEPTED, AnswerAcceptedEvent.class),
            Map.entry(COMMENT_VOTED, CommentVotedEvent.class),
            Map.entry(ANSWER_VOTED, AnswerVotedEvent.class),
            Map.entry(ANSWER_COMMENT_CREATED, AnswerCommentCreatedEvent.class),
            Map.entry(ANSWER_COMMENT_VOTED, AnswerCommentVotedEvent.class),
            Map.entry(QUESTION_COMMENT_CREATED, QuestionCommentCreatedEvent.class),
            Map.entry(QUESTION_COMMENT_VOTED, QuestionCommentVotedEvent.class),
            Map.entry(MENTION, MentionEvent.class),
            Map.entry(USER_FOLLOWED, UserFollowedEvent.class),
            Map.entry(BADGE_AWARDED, BadgeAwardedEvent.class),
            Map.entry(CONTENT_REVIEWED, ContentReviewedEvent.class),
            Map.entry(CONTENT_MODERATED, ContentModeratedEvent.class),
            Map.entry(REPORT_RESOLVED, ReportResolvedEvent.class),
            Map.entry(ACCOUNT_PUNISHED, AccountPunishedEvent.class),
            Map.entry(ACCOUNT_UNBANNED, AccountPunishmentLiftedEvent.class),
            Map.entry(ACCOUNT_UNMUTED, AccountPunishmentLiftedEvent.class),
            Map.entry(USER_BLOCKED, UserBlockedEvent.class),
            Map.entry(ANNOUNCEMENT_POPUP, AnnouncementPopupEvent.class),
            Map.entry(APPEAL_RESOLVED, AppealResolvedEvent.class));

    private NotificationEventTypes() {
    }

    /** @return 该类型对应的事件 record 类；未知类型返回 null（消费方忽略并告警） */
    public static Class<?> eventClassOf(String type) {
        return type == null ? null : TYPES.get(type);
    }
}
