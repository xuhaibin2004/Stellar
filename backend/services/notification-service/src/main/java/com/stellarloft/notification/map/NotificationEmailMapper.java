package com.stellarloft.notification.map;

import com.stellarloft.mail.api.MailCategoryRef;
import com.stellarloft.notification.vo.NotificationResponse;
import com.stellarloft.notification.entity.Notification;

/**
 * 站内通知 → 邮件类别 / 站内路径的防腐层。
 *
 * <p>为什么放在 notification 包而不是 mail 包：mail 模块不 import notification，
 * 只接收中性的 {@code MailTrigger}；所有「通知类型」的知识都收敛在这里，
 * 新增通知类型时只改这一个文件 + 对应单测，mail 模块零改动。
 */
public final class NotificationEmailMapper {

    /**
     * 返回 null 表示不发邮件。
     *
     * <p>不发邮件的五类：LIKE_POST / FAVORITE_POST（站内足够）、BADGE_EARNED（激励）、
     * DIGEST（由 DigestMailListener 专门投递，不走本映射；这里保持 null 防止双发）、SYSTEM（无入口）。
     * 治理四类归 SECURITY：总开关开启时始终发送，不受四类开关影响。
     */
    public static MailCategoryRef categoryOf(String type) {
        if (type == null) {
            return null;
        }
        return switch (type) {
            case Notification.TYPE_COMMENT_POST, Notification.TYPE_REPLY_COMMENT,
                 Notification.TYPE_ANSWER_COMMENT, Notification.TYPE_REPLY_ANSWER_COMMENT,
                 Notification.TYPE_COMMENT_QUESTION, Notification.TYPE_REPLY_QUESTION_COMMENT ->
                MailCategoryRef.COMMENT;
            case Notification.TYPE_MENTION -> MailCategoryRef.MENTION;
            case Notification.TYPE_ANSWER_QUESTION, Notification.TYPE_ACCEPT_ANSWER -> MailCategoryRef.QA;
            case Notification.TYPE_FOLLOW_USER -> MailCategoryRef.FOLLOW;
            case Notification.TYPE_REPORT_RESULT, Notification.TYPE_CONTENT_MODERATED,
                 Notification.TYPE_CONTENT_REVIEWED, Notification.TYPE_ACCOUNT_PUNISHED -> MailCategoryRef.SECURITY;
            default -> null;
        };
    }

    /**
     * 站内相对路径；与前端 {@code resolveNotificationTarget} 同口径。
     *
     * <p>顺序不能变：问题优先（带回答锚点）→ 关注走触发者主页 → 举报走「我的举报」→ 帖子（带评论锚点）→ 通知页。
     */
    public static String linkPathOf(NotificationResponse notification) {
        if (notification == null) {
            return "/notifications";
        }
        if (notification.questionId() != null) {
            // 顺序：?query 必须在 #hash 之前；问题评论不挂在回答下：没有 #answer- 锚点，优先定位到具体评论
            if (notification.questionCommentId() != null) {
                return "/questions/" + notification.questionId()
                        + "?questionComment=" + notification.questionCommentId();
            }
            String anchor = notification.answerId() != null ? "#answer-" + notification.answerId() : "";
            if (notification.answerCommentId() != null) {
                return "/questions/" + notification.questionId()
                        + "?answerComment=" + notification.answerCommentId() + anchor;
            }
            return "/questions/" + notification.questionId() + anchor;
        }
        if (Notification.TYPE_FOLLOW_USER.equals(notification.type()) && notification.actor() != null) {
            return "/users/" + notification.actor().id();
        }
        if (Notification.TYPE_REPORT_RESULT.equals(notification.type())) {
            return "/reports/mine";
        }
        if (notification.postId() != null) {
            return "/posts/" + notification.postId()
                    + (notification.commentId() != null ? "#comment-" + notification.commentId() : "");
        }
        return "/notifications";
    }

    private NotificationEmailMapper() {
    }
}
