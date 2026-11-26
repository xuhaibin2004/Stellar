package com.stellarloft.common.util;

/**
 * LIKE 关键词清洗工具（纯函数，便于单测）。
 * 关键词中的 %、_、\ 一律剥离，防止通配符注入放大结果集
 * （例如搜索 "%" 等价于 LIKE '%%' 会命中全表）。
 */
public final class SqlLikeSupport {

    private SqlLikeSupport() {
    }

    /**
     * 剥离关键词中的 LIKE 通配符（% _ \）并去除首尾空白。
     *
     * @return 清洗后的关键词；若输入为空白或清洗后为空，返回空字符串
     */
    public static String stripWildcards(String keyword) {
        // 不用 Spring 的 StringUtils.hasText：common-core 保持零框架依赖
        if (keyword == null || keyword.isBlank()) {
            return "";
        }
        // 先剥离通配符再 trim：剥离可能让首尾重新暴露空白（如 "Spring Boot % "）
        return keyword.replace("%", "")
                .replace("_", "")
                .replace("\\", "")
                .trim();
    }
}
