package com.stellarloft.content.converter;

import com.stellarloft.content.entity.Tag;
import com.stellarloft.content.entity.TagAlias;
import com.stellarloft.content.vo.AdminTagResponse;
import com.stellarloft.content.vo.PostListItemResponse;
import com.stellarloft.content.vo.TagRef;
import com.stellarloft.content.vo.TagResponse;

import java.util.List;

/** Tag 的 Entity ↔ VO 转换。别名的转换在 {@link TagAliasConverter}。 */
public final class TagConverter {

    private TagConverter() {
    }

    public static TagRef toRef(Tag tag) {
        return new TagRef(tag.getId(), tag.getName());
    }

    public static PostListItemResponse.TagBrief toBrief(Tag tag) {
        return new PostListItemResponse.TagBrief(tag.getId(), tag.getName());
    }

    public static TagResponse toResponse(Tag tag) {
        return toResponse(tag, null);
    }

    /**
     * 带「当前查看者是否已关注」的标签响应（标签关注轮次 V52 新增）。
     *
     * @param following 游客与列表类接口传 null（前端据 null 隐藏关注按钮）
     */
    public static TagResponse toResponse(Tag tag, Boolean following) {
        return new TagResponse(tag.getId(), tag.getName(), tag.getPostCount(), tag.getQuestionCount(),
                tag.active(), tag.getDescription(), tag.getFollowerCount(), following);
    }

    /** 后台响应：别名由调用方批量加载后传入（禁止 N+1） */
    public static AdminTagResponse toAdminResponse(Tag tag, List<TagAlias> aliases) {
        return new AdminTagResponse(tag.getId(), tag.getName(), tag.getDescription(),
                tag.getPostCount(), tag.getQuestionCount(), tag.active(),
                TagAliasConverter.toItems(aliases), tag.getCreatedAt(), tag.getUpdatedAt());
    }
}
