package com.stellarloft.identity.api;

/** 注销时撤销某用户对他人帖子的点赞/收藏，需要回滚帖子作者的获赞数与声望。 */
public record PostInteractionRevocation(
        Long authorId,
        Long postId,
        int likeCount,
        int favoriteCount
) {
}
