package com.stellarloft.content.service;

/** 单内容及其评论树的级联清理；调用方负责持有内容主行锁与跨域计数修正。 */
public interface ContentCascadeDeleteService {

    void deletePost(Long postId);

    void deleteQuestion(Long questionId);

    void deleteAnswer(Long answerId);

    int deletePostComment(Long commentId);

    int deleteAnswerComment(Long commentId);

    int deleteQuestionComment(Long commentId);
}
