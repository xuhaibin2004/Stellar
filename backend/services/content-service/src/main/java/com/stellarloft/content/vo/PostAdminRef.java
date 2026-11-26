package com.stellarloft.content.vo;

/**
 * 后台治理用的帖子引用：与 {@link PostRef} 的区别是<b>允许读到 HIDDEN 与 DRAFT</b>，
 * 并带出状态与三个标志位。
 *
 * <p>为什么需要它：治理动作的 Service 签名（setPinned / setHidden …）不带 operator，
 * 「版主只能处置 USER 的内容」这条角色校验只能在 moderation 侧做，
 * 因此处置前必须先拿到目标作者与当前状态；reportRef 只放行 PUBLISHED，不够用。
 */
public record PostAdminRef(
        Long id,
        Long authorId,
        String title,
        String status,
        boolean isPinned,
        boolean isFeatured,
        boolean isLocked
) {
}