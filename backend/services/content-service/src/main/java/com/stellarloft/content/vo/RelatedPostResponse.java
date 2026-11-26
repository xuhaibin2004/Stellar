package com.stellarloft.content.vo;

import com.stellarloft.content.vo.PostListItemResponse;

/**
 * 相关推荐单条响应（接口 129）。
 *
 * @param post       复用既有帖子列表 DTO
 * @param reasonType 理由类型的 wire 值（SAME_TAG / SAME_BOARD，极端情况 FRESH）
 * @param reasonText 中文理由文案（如「同标签「Java」」）
 */
public record RelatedPostResponse(
        PostListItemResponse post,
        String reasonType,
        String reasonText) {
}