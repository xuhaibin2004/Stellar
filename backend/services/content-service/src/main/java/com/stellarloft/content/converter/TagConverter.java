package com.stellarloft.content.converter;

import com.stellarloft.content.entity.Tag;
import com.stellarloft.content.vo.PostListItemResponse;
import com.stellarloft.content.vo.TagRef;
import com.stellarloft.content.vo.TagResponse;

/** Tag 的 Entity ↔ VO 转换。 */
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
        return new TagResponse(tag.getId(), tag.getName(), tag.getPostCount(), tag.getQuestionCount());
    }
}
