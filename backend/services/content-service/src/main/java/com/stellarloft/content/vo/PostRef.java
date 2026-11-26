package com.stellarloft.content.vo;

/**
 * 帖子的最小对外摘要，供其他模块（评论 / 互动 / 通知 / 治理）使用。
 *
 * <p>不暴露正文：调用方只能拿到「这是哪个帖子、谁写的、标题是什么、是否锁定」，
 * 避免其他模块反向依赖 content 的实体或 Mapper。
 *
 * @param isLocked 锁定后禁止新评论（治理域轮次新增；评论创建走 requireCommentableRef 时恒 false）
 */
public record PostRef(Long id, Long authorId, String title, boolean isLocked) {
}