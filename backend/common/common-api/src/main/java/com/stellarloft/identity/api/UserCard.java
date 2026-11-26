package com.stellarloft.identity.api;

/**
 * 用户卡片摘要：粉丝 / 关注列表项。
 *
 * <p>相比 {@link UserBrief} 多一个 bio（列表里要展示简介），仍不含 email / phone / status 等敏感字段。
 * 刻意不改 UserBrief 的签名：作者摘要与跟进卡片的用途不同，混用会让两边都被迫带多余字段。
 */
public record UserCard(
        Long id,
        String username,
        String nickname,
        String avatarUrl,
        String bio
) {
}