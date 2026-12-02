package com.stellarloft.content.converter;

import com.stellarloft.content.entity.TagAlias;
import com.stellarloft.content.vo.TagAliasItem;

import java.util.List;

/**
 * TagAlias 的 Entity ↔ VO 转换（标签治理轮次新增）。
 *
 * <p>独立成类而不是并入 {@link TagConverter}：架构门禁（{@code ArchitectureGateTest#everyEntityHasConverter}）
 * 要求每个实体都有一个同名 converter，别名与标签是两个独立实体。
 */
public final class TagAliasConverter {

    private TagAliasConverter() {
    }

    public static TagAliasItem toItem(TagAlias alias) {
        return new TagAliasItem(alias.getId(), alias.getAlias(), alias.getSource(),
                alias.getMergedFromTagId(), alias.getCreatedAt());
    }

    /** 批量转换（后台分页 / 详情用），入参为 null 时返回空列表而不是 null */
    public static List<TagAliasItem> toItems(List<TagAlias> aliases) {
        return aliases == null ? List.of() : aliases.stream().map(TagAliasConverter::toItem).toList();
    }
}
