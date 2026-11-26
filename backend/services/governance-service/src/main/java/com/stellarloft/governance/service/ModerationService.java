package com.stellarloft.governance.service;

import com.stellarloft.governance.vo.ModerationResultResponse;

/**
 * 内容处置编排：角色校验 → 调用内容所属模块的处置方法 → 写审计 → 发通知事件。
 *
 * <p>moderation 不直接改业务表：计数、级联、热度口径全部留在 content / qa / comment，
 * 这里只负责「谁能做、做了要记账、做完要通知」。
 *
 * <p>角色约束（URL 权限之外的第二道防线）：MODERATOR 只能处置作者为 USER 的内容；
 * 作者为 MODERATOR / ADMIN 时仅 ADMIN 可处置。
 */
public interface ModerationService {

    ModerationResultResponse pinPost(Long operatorId, Long postId, boolean pinned, String reason);

    ModerationResultResponse featurePost(Long operatorId, Long postId, boolean featured, String reason);

    ModerationResultResponse hidePost(Long operatorId, Long postId, boolean hidden, String reason);

    ModerationResultResponse lockPost(Long operatorId, Long postId, boolean locked, String reason);

    void deletePost(Long operatorId, Long postId, String reason);

    ModerationResultResponse pinQuestion(Long operatorId, Long questionId, boolean pinned, String reason);

    ModerationResultResponse featureQuestion(Long operatorId, Long questionId, boolean featured, String reason);

    ModerationResultResponse hideQuestion(Long operatorId, Long questionId, boolean hidden, String reason);

    ModerationResultResponse lockQuestion(Long operatorId, Long questionId, boolean locked, String reason);

    void deleteQuestion(Long operatorId, Long questionId, String reason);

    ModerationResultResponse hideAnswer(Long operatorId, Long answerId, boolean hidden, String reason);

    void deleteAnswer(Long operatorId, Long answerId, String reason);

    void deleteComment(Long operatorId, Long commentId, String reason);

    /**
     * 管理员删除回答评论（第十八轮新增）：与作者删除同口径——
     * 删顶级评论时级联删其下回复，并按「1 + 回复数」扣减回答的 comment_count。
     * 写审计；通知作者走 AFTER_COMMIT 事件。
     */
    void deleteAnswerComment(Long operatorId, Long answerCommentId, String reason);

    /**
     * 管理员删除问题评论（第二十一轮）：跳过作者 / 提问者校验，级联与计数口径与作者删除一致。
     * 写审计；通知作者走 AFTER_COMMIT 事件。
     */
    void deleteQuestionComment(Long operatorId, Long questionCommentId, String reason);

    /**
     * 管理员删除违规私信（软删为 DELETED，双方看到「该消息已被删除」占位）。
     * 写审计；不发通知（私信删除不暴露给第三方，双方只在会话里看到占位）。
     */
    void deleteMessage(Long operatorId, Long messageId, String reason);
}