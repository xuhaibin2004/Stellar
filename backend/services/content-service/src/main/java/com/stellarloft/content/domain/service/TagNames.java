package com.stellarloft.content.domain.service;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;

/**
 * 标签名归一化工具（纯函数，便于单测与跨模块复用）。
 *
 * <p>帖子与问题共用同一套规则（两者都写 t_tag）：
 * 去空白、trim、<b>大小写不敏感</b>去重（保留首次出现的原文与顺序）、数量与单名长度上限。
 * 注意与第一轮技术栈标签的 {@code String.distinct()}（大小写敏感）不同，内容域标签按需求不区分大小写。
 */
public final class TagNames {

    /** 单个标签长度上限（与 t_tag.name VARCHAR(20) 一致） */
    public static final int MAX_LENGTH = 20;

    private TagNames() {
    }

    /**
     * 归一化标签名列表。
     *
     * @param raw     原始输入（可空）
     * @param maxTags 允许的标签数量上限
     * @return 去重后的标签名（保序）；输入为空时返回空列表，是否允许为空由调用方决定
     * @throws BizException 数量超过 maxTags 或单个名称过长（10001）
     */
    public static List<String> normalize(List<String> raw, int maxTags) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        LinkedHashMap<String, String> distinct = new LinkedHashMap<>();
        for (String value : raw) {
            if (!StringUtils.hasText(value)) {
                continue;
            }
            String name = value.trim();
            distinct.putIfAbsent(name.toLowerCase(Locale.ROOT), name);
        }
        List<String> names = new ArrayList<>(distinct.values());
        if (names.size() > maxTags) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "标签最多 " + maxTags + " 个");
        }
        for (String name : names) {
            if (name.length() > MAX_LENGTH) {
                throw new BizException(ErrorCode.VALIDATION_FAILED, "单个标签最多 20 个字符");
            }
        }
        return names;
    }
}