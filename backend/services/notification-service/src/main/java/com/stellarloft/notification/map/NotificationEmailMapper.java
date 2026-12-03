package com.stellarloft.notification.map;

import com.stellarloft.mail.api.MailCategoryRef;
import com.stellarloft.notification.vo.NotificationResponse;
import com.stellarloft.notification.entity.Notification;
import com.stellarloft.notification.entity.NotificationDigestItem;
import com.stellarloft.notification.domain.service.DigestGroup;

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
                 Notification.TYPE_CONTENT_REVIEWED, Notification.TYPE_ACCOUNT_PUNISHED,
                 Notification.TYPE_APPEAL_RESOLVED -> MailCategoryRef.SECURITY;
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
        return resolveTargetPath(notification.type(), null,
                notification.questionId(), notification.answerId(),
                notification.answerCommentId(), notification.questionCommentId(),
                notification.postId(), notification.commentId(),
                notification.actor() == null ? null : notification.actor().id());
    }

    /**
     * 摘要分组样本的站内相对路径：分组只保留聚合 key 与 6 个目标 ID，
     * 通知类型知识缺失时按分组名（FOLLOW / REPORT）与 ID 组合降级推断，老快照行缺 ID 也能兜底。
     */
    public static String linkPathOf(DigestGroup group) {
        if (group == null) {
            return "/notifications";
        }
        return resolveTargetPath(null, group.groupKey().name(),
                group.questionId(), group.answerId(),
                group.answerCommentId(), group.questionCommentId(),
                group.postId(), group.commentId(), group.actorId());
    }

    /**
     * 站内摘要分组快照的站内相对路径：与 {@link #linkPathOf(DigestGroup)} 同口径，
     * 供 {@code NotificationDigestConverter} 为 API 响应填充权威 {@code targetPath}。
     */
    public static String linkPathOf(NotificationDigestItem item) {
        if (item == null) {
            return "/notifications";
        }
        return resolveTargetPath(null, item.getGroupKey(),
                item.getQuestionId(), item.getAnswerId(),
                item.getAnswerCommentId(), item.getQuestionCommentId(),
                item.getPostId(), item.getCommentId(), item.getActorId());
    }

    /**
     * 共享跳转路径计算（纯函数）。分支顺序不可调换：
     * 问题优先（?query 必须在 #hash 之前；问题评论不挂在回答下，没有 #answer- 锚点）
     * → 关注走触发者主页 → 举报走「我的举报」→ 帖子（带评论锚点）→ 通知页兜底。
     *
     * @param notificationType 通知类型常量（摘要分组场景为 null）
     * @param groupKeyName     摘要分组 key 名（单条通知场景为 null）
     */
    private static String resolveTargetPath(String notificationType, String groupKeyName,
                                            Long questionId, Long answerId,
                                            Long answerCommentId, Long questionCommentId,
                                            Long postId, Long commentId, Long actorId) {
        if (questionId != null) {
            if (questionCommentId != null) {
                return "/questions/" + questionId + "?questionComment=" + questionCommentId;
            }
            String anchor = answerId != null ? "#answer-" + answerId : "";
            if (answerCommentId != null) {
                return "/questions/" + questionId + "?answerComment=" + answerCommentId + anchor;
            }
            return "/questions/" + questionId + anchor;
        }
        boolean follow = Notification.TYPE_FOLLOW_USER.equals(notificationType) || "FOLLOW".equals(groupKeyName);
        if (follow && actorId != null) {
            return "/users/" + actorId;
        }
        boolean report = Notification.TYPE_REPORT_RESULT.equals(notificationType) || "REPORT".equals(groupKeyName);
        if (report) {
            return "/reports/mine";
        }
        // 申诉结果跳「我的申诉」：必须放在 postId 分支之前——申诉单可能带 contextId 之外的业务 ID，
        // 且申诉没有 post 维度，落到下面的 /posts/{id} 会 404
        boolean appeal = Notification.TYPE_APPEAL_RESOLVED.equals(notificationType) || "APPEAL".equals(groupKeyName);
        if (appeal) {
            return "/appeals/mine";
        }
        if (postId != null) {
            return "/posts/" + postId + (commentId != null ? "#comment-" + commentId : "");
        }
        return "/notifications";
    }

    private NotificationEmailMapper() {
    }
}
