package com.stellarloft.governance.dto;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.util.SqlLikeSupport;
import com.stellarloft.moderation.api.SensitiveWordConstants;
import org.springframework.util.StringUtils;

/**
 * 后台词库列表筛选参数（{@code GET /api/admin/sensitive-words}）。
 *
 * <p>集中校验的收益与 {@link AdminLogQuery} 同构：Controller 只负责收集参数，
 * Service 拿到的查询对象恒为合法形态（关键词已剥通配符、分类与模式已归一大写、
 * {@code ALL} 已收敛成 {@code null}）。非法值在这里就变成 {@code 400/10001}，
 * 绝不会带着脏条件进到 SQL。
 *
 * <p><b>为什么关键词必须先剥通配符</b>：{@code LIKE '%' } 会命中全表。管理员搜索框里
 * 粘进一个 {@code %} 就等于把整张词表拉出来分页——不仅慢，还把全量敏感词一次性堆到
 * 后台响应里。{@link SqlLikeSupport#stripWildcards} 把 {@code % _ \} 全部剥离。
 */
public record SensitiveWordQuery(
        String keyword,
        String category,
        Boolean active,
        String matchMode
) {

    /** 筛选器「不过滤」哨兵值（分类与匹配模式共用） */
    public static final String FILTER_ALL = "ALL";

    public SensitiveWordQuery {
        keyword = keyword == null ? "" : keyword;
    }

    /**
     * 校验并归一化筛选参数。
     *
     * @param keyword   关键词（可空；已剥通配符并 trim）
     * @param category  {@code ALL} / 空 → 不过滤；否则必须是 6 个合法分类之一
     * @param active    {@code null} → 不过滤
     * @param matchMode {@code ALL} / 空 → 不过滤；否则必须是合法匹配模式
     * @throws BizException 400/10001：分类或匹配模式非法
     */
    public static SensitiveWordQuery of(String keyword, String category, Boolean active, String matchMode) {
        return new SensitiveWordQuery(
                SqlLikeSupport.stripWildcards(keyword),
                canonicalFilter(category, SensitiveWordConstants::canonicalCategory, "分类"),
                active,
                canonicalFilter(matchMode, SensitiveWordConstants::canonicalMatchMode, "匹配模式"));
    }

    /** 是否带关键词（空串表示不过滤） */
    public boolean hasKeyword() {
        return !keyword.isEmpty();
    }

    private static String canonicalFilter(String raw, java.util.function.Function<String, String> canonicalizer,
                                          String label) {
        if (!StringUtils.hasText(raw) || FILTER_ALL.equalsIgnoreCase(raw.trim())) {
            return null;
        }
        String canonical = canonicalizer.apply(raw);
        if (canonical == null) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, label + "筛选值不合法");
        }
        return canonical;
    }
}
