package com.stellarloft.content.domain.service;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;

/**
 * 板块资料的输入规范化与校验（纯函数）。
 *
 * <p>与 {@code QuotaPolicy} / {@code QuestionHotScore} 同风格：无状态、可直接单测。
 */
public final class BoardPolicy {

    private static final int NAME_MIN = 2;
    private static final int NAME_MAX = 20;
    private static final int SORT_ORDER_MIN = 0;
    private static final int SORT_ORDER_MAX = 999;
    /** 与种子数据的 10/20/30… 留出插入空间 */
    private static final int DEFAULT_SORT_ORDER = 100;

    private BoardPolicy() {
    }

    /** slug 只做 trim；格式约束由 Controller 的 {@code @Pattern} 保证 */
    public static String normalizeSlug(String raw) {
        return raw == null ? "" : raw.trim();
    }

    public static String requireName(String raw) {
        String trimmed = raw == null ? "" : raw.trim();
        if (trimmed.length() < NAME_MIN || trimmed.length() > NAME_MAX) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "名称须为 2-20 个字符");
        }
        return trimmed;
    }

    public static int normalizeSortOrder(Integer raw) {
        if (raw == null) {
            return DEFAULT_SORT_ORDER;
        }
        if (raw < SORT_ORDER_MIN || raw > SORT_ORDER_MAX) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "排序值须为 0-999");
        }
        return raw;
    }
}
