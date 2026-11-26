package com.stellarloft.content.event;

import java.util.List;

/**
 * 跨模块只读事件：某条公开内容里提到了若干用户。
 *
 * <p>放在 {@code mention/event} 而不是 {@code mention/service}，是为了让生产方（mention）
 * 与消费方（notification）都只依赖这个 record——notification 不反向依赖 mention.service。
 *
 * <p>事件在内容业务事务内发布，监听器用 AFTER_COMMIT；业务回滚不会产生幽灵通知。
 * 事件只带 ID 与标题文案素材，绝不带正文、用户名列表或用户隐私。
 *
 * @param targetType       POST / QUESTION / ANSWER / COMMENT / ANSWER_COMMENT / QUESTION_COMMENT
 * @param title            帖子 / 问题标题；回答、回答评论与问题评论用所属问题标题；评论用所属帖子标题
 * @param mentionedUserIds 已解析、已排除 actor 与主接收者、已去重、非空的接收者 ID 列表
 */
public record MentionEvent(
        Long actorId,
        String targetType,
        Long postId,
        Long questionId,
        Long answerId,
        Long commentId,
        Long answerCommentId,
        Long questionCommentId,
        String title,
        List<Long> mentionedUserIds
) {
    public static final String TARGET_POST = "POST";
    public static final String TARGET_QUESTION = "QUESTION";
    public static final String TARGET_ANSWER = "ANSWER";
    public static final String TARGET_COMMENT = "COMMENT";

    /** 第十八轮新增：回答评论（第五类公开内容） */
    public static final String TARGET_ANSWER_COMMENT = "ANSWER_COMMENT";

    /** 第二十一轮新增：问题评论（第六类公开内容） */
    public static final String TARGET_QUESTION_COMMENT = "QUESTION_COMMENT";

    /**
     * 9 参兼容构造（第十八轮调用方）：问题评论目标为空。
     */
    public MentionEvent(Long actorId, String targetType, Long postId, Long questionId,
                        Long answerId, Long commentId, Long answerCommentId, String title,
                        List<Long> mentionedUserIds) {
        this(actorId, targetType, postId, questionId, answerId, commentId, answerCommentId, null,
                title, mentionedUserIds);
    }

    /**
     * 8 参兼容构造（第十八轮前调用方）：回答评论目标为空。
     * 保留是为了既有四类提醒生产方与测试零改动。
     */
    public MentionEvent(Long actorId, String targetType, Long postId, Long questionId,
                        Long answerId, Long commentId, String title, List<Long> mentionedUserIds) {
        this(actorId, targetType, postId, questionId, answerId, commentId, null, title, mentionedUserIds);
    }

    /** 固化接收者列表，防止调用方后续修改影响异步监听器 */
    public MentionEvent {
        mentionedUserIds = mentionedUserIds == null ? List.of() : List.copyOf(mentionedUserIds);
    }
}