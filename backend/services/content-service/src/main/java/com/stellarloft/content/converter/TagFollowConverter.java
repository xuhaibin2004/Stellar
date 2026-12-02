package com.stellarloft.content.converter;

import com.stellarloft.content.entity.TagFollow;
import com.stellarloft.content.vo.TagFollowResponse;

/**
 * TagFollow 的 Entity → VO 转换（标签关注轮次 V52 新增）。
 *
 * <p>独立成类而不是并入 {@link TagConverter}：架构门禁（{@code ArchitectureGateTest#everyEntityHasConverter}）
 * 要求每个实体都有一个同名 converter，关注关系与标签是两个独立实体。
 *
 * <p>注意 {@code followerCount} <b>不在</b> {@link TagFollow} 上：它是 {@code t_tag} 的冗余计数，
 * 由调用方读回后传入，这里只负责「缺省 0」的兜底，避免 VO 里出现 null 计数。
 */
public final class TagFollowConverter {

    private TagFollowConverter() {
    }

    /**
     * 组装关注结果。
     *
     * @param tagId         标签 ID
     * @param following     操作后的关注状态
     * @param followerCount 操作后的关注人数（可空，null 视为 0）
     */
    public static TagFollowResponse toResponse(Long tagId, boolean following, Integer followerCount) {
        return new TagFollowResponse(tagId, following, followerCount == null ? 0 : followerCount);
    }

    /** 关注成功（幂等：重复关注也走这里） */
    public static TagFollowResponse followed(TagFollow relation, Integer followerCount) {
        return toResponse(relation.getTagId(), true, followerCount);
    }
}
