package com.stellarloft.content.vo;

/**
 * 后台治理用的问题引用：允许读到 HIDDEN，带出状态与三个标志位。
 *
 * <p>与 {@link QuestionRef} 分开的原因同帖子的 PostAdminRef：处置动作的 Service 签名不带 operator，
 * 「版主只能处置 USER 的内容」必须在 moderation 侧先读作者与状态再决定。
 */
public record QuestionAdminRef(
        Long id,
        Long authorId,
        String title,
        String status,
        boolean isPinned,
        boolean isFeatured,
        boolean isLocked
) {
}