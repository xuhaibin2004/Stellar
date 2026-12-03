package com.stellarloft.notification.domain.service;

import com.stellarloft.notification.entity.Notification;

/**
 * 摘要分组：把 13+ 个通知类型收成 12 个展示分组。
 * 只影响摘要展示，不改变通知本身的 type。
 */
public enum DigestGroupKey {
    COMMENT,
    INTERACTION,
    QA,
    FOLLOW,
    MENTION,
    BADGE,
    REVIEW,
    MODERATION,
    PUNISHMENT,
    REPORT,
    /** 申诉结果（申诉系统新增）：与举报结果分开成组，用户能一眼分清「举报别人」与「自己被处置后申诉」 */
    APPEAL,
    SYSTEM,
    OTHER;

    /** 通知类型 → 摘要分组；未知类型进 OTHER（DIGEST 不会出现在聚合里，防御式归 OTHER） */
    public static DigestGroupKey of(String notificationType) {
        if (notificationType == null) {
            return OTHER;
        }
        return switch (notificationType) {
            case Notification.TYPE_COMMENT_POST, Notification.TYPE_REPLY_COMMENT,
                 Notification.TYPE_ANSWER_COMMENT, Notification.TYPE_REPLY_ANSWER_COMMENT,
                 Notification.TYPE_COMMENT_QUESTION, Notification.TYPE_REPLY_QUESTION_COMMENT -> COMMENT;
            case Notification.TYPE_LIKE_POST, Notification.TYPE_FAVORITE_POST -> INTERACTION;
            case Notification.TYPE_VOTE_ANSWER, Notification.TYPE_VOTE_ANSWER_COMMENT,
                 Notification.TYPE_VOTE_QUESTION_COMMENT, Notification.TYPE_VOTE_POST_COMMENT -> INTERACTION;
            case Notification.TYPE_ANSWER_QUESTION, Notification.TYPE_ACCEPT_ANSWER -> QA;
            case Notification.TYPE_FOLLOW_USER -> FOLLOW;
            case Notification.TYPE_MENTION -> MENTION;
            case Notification.TYPE_BADGE_EARNED -> BADGE;
            case Notification.TYPE_CONTENT_REVIEWED -> REVIEW;
            case Notification.TYPE_CONTENT_MODERATED -> MODERATION;
            case Notification.TYPE_ACCOUNT_PUNISHED,
                 Notification.TYPE_ACCOUNT_UNBANNED,
                 Notification.TYPE_ACCOUNT_UNMUTED -> PUNISHMENT;
            case Notification.TYPE_REPORT_RESULT -> REPORT;
            case Notification.TYPE_APPEAL_RESOLVED -> APPEAL;
            case Notification.TYPE_SYSTEM -> SYSTEM;
            default -> OTHER;
        };
    }

    /** 中文标签：后端唯一口径，前端只展示 label，不再维护一份映射 */
    public String label() {
        return switch (this) {
            case COMMENT -> "评论与回复";
            case INTERACTION -> "点赞与收藏";
            case QA -> "问答";
            case FOLLOW -> "关注";
            case MENTION -> "@提醒";
            case BADGE -> "徽章";
            case REVIEW -> "审核结果";
            case MODERATION -> "内容处置";
            case PUNISHMENT -> "处罚与解封";
            case REPORT -> "举报结果";
            case APPEAL -> "申诉结果";
            case SYSTEM -> "系统";
            case OTHER -> "其他";
        };
    }

    /** 数据库 / 历史数据里的字符串 → 枚举；非法值回退 OTHER */
    public static DigestGroupKey parse(String value) {
        if (value == null) {
            return OTHER;
        }
        try {
            return valueOf(value);
        } catch (IllegalArgumentException e) {
            return OTHER;
        }
    }
}