package com.stellarloft.governance.event;

/**
 * 内容被治理处置事件（事务提交后异步通知作者）。
 *
 * <p>跳转目标按类型只填一组：帖子 postId；问题 questionId；回答 questionId+answerId；
 * 评论 postId+commentId；回答评论 questionId+answerId+answerCommentId；问题评论 questionId+questionCommentId。
 *
 * @param recipientId 内容作者；与 actorId 相同时通知服务跳过（自己处置自己不通知）
 * @param actorId     操作人
 * @param targetType  POST / QUESTION / ANSWER / COMMENT / ANSWER_COMMENT / QUESTION_COMMENT
 * @param title       标题快照（回答、评论与回答评论没有标题，传 null）
 * @param verb        处置动词，如「隐藏」「恢复显示」「删除」「置顶」「锁定」
 */
public record ContentModeratedEvent(
        Long recipientId,
        Long actorId,
        String targetType,
        Long postId,
        Long questionId,
        Long answerId,
        Long commentId,
        Long answerCommentId,
        Long questionCommentId,
        String title,
        String verb
) {

    /**
     * 10 参兼容构造（第十八轮调用方）：问题评论目标为空。
     */
    public ContentModeratedEvent(Long recipientId, Long actorId, String targetType, Long postId,
                                 Long questionId, Long answerId, Long commentId, Long answerCommentId,
                                 String title, String verb) {
        this(recipientId, actorId, targetType, postId, questionId, answerId, commentId, answerCommentId, null,
                title, verb);
    }

    /**
     * 9 参兼容构造（第十八轮前的 7 处 publishContent 调用）：回答评论目标为空。
     */
    public ContentModeratedEvent(Long recipientId, Long actorId, String targetType, Long postId,
                                 Long questionId, Long answerId, Long commentId, String title, String verb) {
        this(recipientId, actorId, targetType, postId, questionId, answerId, commentId, null, title, verb);
    }
}