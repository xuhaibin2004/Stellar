package com.stellarloft.notification.domain.service;

import java.time.LocalDateTime;

/** 合并后的摘要分组（一个 groupKey 一行）。 */
public record DigestGroup(
        DigestGroupKey groupKey,
        int itemCount,
        Long actorId,
        String sampleContent,
        Long postId,
        Long commentId,
        Long questionId,
        Long answerId,
        Long answerCommentId,
        Long questionCommentId,
        LocalDateTime latestAt) {
}