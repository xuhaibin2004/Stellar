package com.stellarloft.identity.api;

/** 注销时撤销某用户对他人回答的赞同，需要回滚回答作者的声望。 */
public record AnswerInteractionRevocation(
        Long authorId,
        Long answerId,
        int upvoteCount
) {
}
