package com.stellarloft.content.service;

import com.stellarloft.content.event.MentionEvent;
import com.stellarloft.content.domain.service.MentionParser;

/**
 * @ 提醒入口：六类公开内容在「首次公开可见」或「产生讨论」时调用。
 *
 * <p>模块边界：content / qa / qa.comment / comment → mention → user；mention 不依赖 notification，
 * 通知落库与推送由 notification 消费 {@link com.stellarloft.content.event.MentionEvent} 完成。
 * 所有方法都吞掉解析 / 查人异常，只记 warn——内容创建、发布、审核通过不能因为提醒失败而回滚。
 */
public interface MentionService {

    /** 帖子首次公开（创建即发布 / 草稿发布 / 驳回重提 / 待审通过） */
    void onPostPublished(Long postId, Long authorId, String title, String contentMarkdown);

    /** 问题首次公开 */
    void onQuestionPublished(Long questionId, Long authorId, String title, String contentMarkdown);

    /**
     * 回答首次公开（提示词 §7.3 的原始签名，不带主接收者排除）。
     * 默认委托给六参重载，{@code excludeUserId = null}。
     */
    default void onAnswerPublished(Long questionId, Long answerId, Long authorId,
                                   String questionTitle, String contentMarkdown) {
        onAnswerPublished(questionId, answerId, authorId, questionTitle, contentMarkdown, null);
    }

    /**
     * 回答首次公开（带主接收者排除）：提问者已收到 ANSWER_QUESTION，不再收同一条内容的 MENTION。
     *
     * <p>提示词 §7.4 要求「回答传 question.authorId() 作为 excludeUserId」，但 §7.3 的五参签名
     * 没有该参数；mention 模块又不能反向依赖 qa 查提问者。故保留五参签名为 {@code default}，
     * 增加六参重载由 AnswerServiceImpl 调用（自查报告已登记为签名级扩展）。
     */
    void onAnswerPublished(Long questionId, Long answerId, Long authorId,
                           String questionTitle, String contentMarkdown, Long excludeUserId);

    /** 评论创建；primaryRecipientId 是本次评论通知的主接收者（用于排除重复提醒） */
    void onCommentCreated(Long postId, Long commentId, Long authorId,
                          String postTitle, String content, Long primaryRecipientId);

    /**
     * 回答评论创建（第十八轮）；primaryRecipientId 是本次评论 / 回复通知的主接收者
     * （顶级 → 回答作者；回复 → 被回复者），用于排除重复提醒。
     *
     * <p>回答评论是纯文本，按 {@code MentionParser.extractPlainText} 解析，规则与帖子评论一致。
     */
    void onAnswerCommentCreated(Long questionId, Long answerId, Long answerCommentId, Long authorId,
                                String questionTitle, String content, Long primaryRecipientId);

    /**
     * 问题评论创建（第二十一轮）；primaryRecipientId 是本次评论 / 回复通知的主接收者
     * （顶级 → 提问者；回复 → 被回复者），用于排除重复提醒。
     *
     * <p>问题评论是纯文本，按 {@code MentionParser.extractPlainText} 解析，规则与回答评论一致。
     */
    void onQuestionCommentCreated(Long questionId, Long questionCommentId, Long authorId,
                                  String questionTitle, String content, Long primaryRecipientId);
}
