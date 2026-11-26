package com.stellarloft.identity.event;

/**
 * 关注了某个用户（业务事务提交后异步转成 FOLLOW_USER 通知）。
 *
 * @param followerId 关注者（通知的 actor）
 * @param followeeId 被关注者（通知的 recipient）
 */
public record UserFollowedEvent(Long followerId, Long followeeId) {
}