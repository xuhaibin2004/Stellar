package com.stellarloft.content.service.impl;

import com.stellarloft.content.map.AccountPurgeMapper;
import com.stellarloft.content.map.ContentCascadeDeleteMapper;
import com.stellarloft.content.service.ContentCascadeDeleteService;
import com.stellarloft.content.support.view.ViewCounter;
import com.stellarloft.content.support.view.ViewDailyBuffer;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;

@Service
@RequiredArgsConstructor
public class ContentCascadeDeleteServiceImpl implements ContentCascadeDeleteService {

    private static final int BATCH_SIZE = 500;

    private final AccountPurgeMapper purgeMapper;
    private final ContentCascadeDeleteMapper cascadeMapper;
    private final ViewCounter viewCounter;
    private final ViewDailyBuffer viewDailyBuffer;

    @Override
    @Transactional
    public void deletePost(Long postId) {
        List<Long> postIds = List.of(postId);
        List<Long> commentIds = purgeMapper.selectPostCommentIdsByPostIds(postIds);
        forEachBatch(commentIds, purgeMapper::logicalDeletePostComments);
        forEachBatch(commentIds, purgeMapper::deleteCommentVotesByCommentIds);
        purgeMapper.deletePostTags(postIds);
        purgeMapper.deletePostLikesByPostIds(postIds);
        purgeMapper.deletePostFavoritesByPostIds(postIds);
        purgeMapper.deletePostViewsByPostIds(postIds);
        purgeMapper.logicalDeletePosts(postIds);
        afterCommit(() -> {
            viewCounter.discardPost(postId);
            viewDailyBuffer.discardPost(postId);
        });
    }

    @Override
    @Transactional
    public void deleteQuestion(Long questionId) {
        List<Long> questionIds = List.of(questionId);
        List<Long> answerIds = purgeMapper.selectAnswerIdsByQuestionIds(questionIds);
        List<Long> answerCommentIds = answerIds.isEmpty() ? List.of()
                : purgeMapper.selectAnswerCommentIdsByAnswerIds(answerIds);
        List<Long> questionCommentIds = purgeMapper.selectQuestionCommentIdsByQuestionIds(questionIds);
        forEachBatch(answerCommentIds, purgeMapper::logicalDeleteAnswerComments);
        forEachBatch(questionCommentIds, purgeMapper::logicalDeleteQuestionComments);
        forEachBatch(answerIds, purgeMapper::logicalDeleteAnswers);
        forEachBatch(answerCommentIds, purgeMapper::deleteAnswerCommentVotesByCommentIds);
        forEachBatch(questionCommentIds, purgeMapper::deleteQuestionCommentVotesByCommentIds);
        forEachBatch(answerIds, purgeMapper::deleteAnswerVotesByAnswerIds);
        forEachBatch(answerIds, purgeMapper::clearAcceptedAnswers);
        purgeMapper.deleteQuestionTags(questionIds);
        purgeMapper.deleteQuestionViewsByQuestionIds(questionIds);
        purgeMapper.logicalDeleteQuestions(questionIds);
        afterCommit(() -> {
            viewCounter.discardQuestion(questionId);
            viewDailyBuffer.discardQuestion(questionId);
        });
    }

    @Override
    @Transactional
    public void deleteAnswer(Long answerId) {
        List<Long> answerIds = List.of(answerId);
        List<Long> commentIds = purgeMapper.selectAnswerCommentIdsByAnswerIds(answerIds);
        forEachBatch(commentIds, purgeMapper::logicalDeleteAnswerComments);
        forEachBatch(commentIds, purgeMapper::deleteAnswerCommentVotesByCommentIds);
        purgeMapper.deleteAnswerVotesByAnswerIds(answerIds);
        purgeMapper.clearAcceptedAnswers(answerIds);
        purgeMapper.logicalDeleteAnswers(answerIds);
    }

    @Override
    @Transactional
    public int deletePostComment(Long commentId) {
        List<Long> ids = cascadeMapper.selectPostCommentTree(commentId);
        forEachBatch(ids, purgeMapper::logicalDeletePostComments);
        forEachBatch(ids, purgeMapper::deleteCommentVotesByCommentIds);
        return ids.size();
    }

    @Override
    @Transactional
    public int deleteAnswerComment(Long commentId) {
        List<Long> ids = cascadeMapper.selectAnswerCommentTree(commentId);
        forEachBatch(ids, purgeMapper::logicalDeleteAnswerComments);
        forEachBatch(ids, purgeMapper::deleteAnswerCommentVotesByCommentIds);
        return ids.size();
    }

    @Override
    @Transactional
    public int deleteQuestionComment(Long commentId) {
        List<Long> ids = cascadeMapper.selectQuestionCommentTree(commentId);
        forEachBatch(ids, purgeMapper::logicalDeleteQuestionComments);
        forEachBatch(ids, purgeMapper::deleteQuestionCommentVotesByCommentIds);
        return ids.size();
    }

    private static void forEachBatch(List<Long> ids, java.util.function.Consumer<List<Long>> action) {
        if (ids == null || ids.isEmpty()) {
            return;
        }
        for (int i = 0; i < ids.size(); i += BATCH_SIZE) {
            action.accept(ids.subList(i, Math.min(i + BATCH_SIZE, ids.size())));
        }
    }

    private static void afterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    if (status == STATUS_COMMITTED) {
                        action.run();
                    }
                }
            });
        } else {
            action.run();
        }
    }
}
