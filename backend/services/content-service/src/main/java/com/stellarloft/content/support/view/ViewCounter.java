package com.stellarloft.content.support.view;

import java.util.Map;

public interface ViewCounter {

    void incrementPost(long postId);

    void incrementQuestion(long questionId);

    Map<Long, ViewCountDelta> claimPostCounts(int limit);

    Map<Long, ViewCountDelta> claimQuestionCounts(int limit);

    /** 当前有未确认增量的内容 bucket 数，供采集器读取，不参与回刷关键路径。 */
    long pendingPostCount();

    /** 当前有未确认增量的内容 bucket 数，供采集器读取，不参与回刷关键路径。 */
    long pendingQuestionCount();

    boolean ackPost(String receiptToken, long postId);

    boolean ackQuestion(String receiptToken, long questionId);

    boolean renewPost(String receiptToken, long postId);

    boolean renewQuestion(String receiptToken, long questionId);

    void discardPost(long postId);

    void discardQuestion(long questionId);
}
