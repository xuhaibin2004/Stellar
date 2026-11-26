package com.stellarloft.identity.api;

/**
 * 用户摘要：帖子列表/详情中的作者信息。
 * 不含 email / phone / status 等敏感字段。
 */
public record UserBrief(
        Long id,
        String username,
        String nickname,
        String avatarUrl,
        String role
) {
}