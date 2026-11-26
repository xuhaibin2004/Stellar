package com.stellarloft.identity.converter;

import com.stellarloft.identity.entity.UserTechTag;

import java.util.List;

/** 用户技术栈标签实体 → 标签文本列表（保持查询顺序）。 */
public final class UserTechTagConverter {

    private UserTechTagConverter() {
    }

    public static List<String> toTags(List<UserTechTag> rows) {
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        return rows.stream().map(UserTechTag::getTagName).toList();
    }
}
