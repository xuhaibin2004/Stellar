package com.stellarloft.common.sensitive;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * 敏感词匹配内核（配置化大小写不敏感子串匹配）。
 *
 * <p>纯算法内核，不含任何 Spring 注解与日志：词条的装载由 common-web 的
 * {@code SensitiveWordMatcherConfiguration} 负责（读取
 * {@code stellar.moderation.sensitive-words}，逗号分隔），业务拒收策略仍由各服务自持
 * {@code SensitiveContentGuard}，本类不承载 BizException / ErrorCode。
 *
 * <p>规则：词条 trim + 去空 + 转小写 + 去重（保持配置顺序）；配置为空时永远返回 false。
 */
public final class SensitiveWordMatcher {

    /** 已归一化（小写）的词条；不可变，配置在启动时固定 */
    private final List<String> words;

    public SensitiveWordMatcher(String configured) {
        this.words = parse(configured);
    }

    /** 任一文本命中任一词条即为 true；null / 空文本与空词库都视为通过 */
    public boolean contains(String... texts) {
        if (words.isEmpty() || texts == null) {
            return false;
        }
        for (String text : texts) {
            if (text == null || text.isEmpty()) {
                continue;
            }
            String lower = text.toLowerCase(Locale.ROOT);
            for (String word : words) {
                if (lower.contains(word)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** 词条数量（供自检与测试断言，不暴露词本身） */
    public int wordCount() {
        return words.size();
    }

    /** 逗号分隔 → trim → 去空 → 小写 → 去重（保持配置顺序） */
    private static List<String> parse(String configured) {
        if (configured == null || configured.isBlank()) {
            return List.of();
        }
        return Arrays.stream(configured.split(","))
                .map(String::trim)
                .filter(word -> !word.isEmpty())
                .map(word -> word.toLowerCase(Locale.ROOT))
                .distinct()
                .toList();
    }
}
