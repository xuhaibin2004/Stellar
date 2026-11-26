package com.stellarloft.content.domain.service;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import com.stellarloft.common.util.SqlLikeSupport;

/**
 * 搜索词清洗与模式生成（纯函数，便于单测）。
 *
 * <p>约定：
 * 1. 控制字符替换为空格，首尾 trim，连续空白折叠为单个空格；长度上限 50（与 {@code @Size} 一致）。
 * 2. 分词按空白切分；双引号从术语中移除（用户输入的引号视为噪音，不作为短语语法）；
 *    大小写不敏感去重，保留首次出现的写法。
 * 3. 只有「所有术语都 ≥2 个 code point」才走 FULLTEXT；任一词不足 2 个 code point
 *    （单字、单字母、纯符号）整体回退 LIKE。
 * 4. 布尔短语：每个词包成 {@code +"词"}，并去掉反斜杠（避免布尔语法/转义问题）。
 * 5. LIKE 模式：转义 {@code \ % _}，<b>不剥离</b>——与公开列表的 SqlLikeSupport 口径刻意不同，
 *    因为编程词里下划线很常见（my_var 不能被搜成 myvar）。
 */
public final class SearchQueryNormalizer {

    public static final int MAX_LENGTH = 50;

    private SearchQueryNormalizer() {
    }

    public static String normalize(String raw) {
        if (raw == null) {
            return "";
        }
        String text = raw.replaceAll("\\p{Cntrl}", " ").trim().replaceAll("\\s+", " ");
        if (text.length() > MAX_LENGTH) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "搜索词最多 50 个字符");
        }
        return text;
    }

    /** 空白分词、去引号、大小写不敏感去重，保留首次出现的写法。 */
    public static List<String> terms(String normalized) {
        if (normalized == null || normalized.isBlank()) {
            return List.of();
        }
        Map<String, String> distinct = new LinkedHashMap<>();
        for (String part : normalized.split("\\s+")) {
            String term = part.replace("\"", "").trim();
            if (term.isEmpty()) {
                continue;
            }
            distinct.putIfAbsent(term.toLowerCase(Locale.ROOT), term);
        }
        return List.copyOf(distinct.values());
    }

    /** 所有术语都 ≥2 个 code point 才走全文。 */
    public static boolean fullTextEligible(List<String> terms) {
        return !terms.isEmpty() && terms.stream()
                .allMatch(term -> term.codePointCount(0, term.length()) >= 2);
    }

    /** 生成 BOOLEAN MODE 查询：{@code +"Spring" +"Boot"}。调用前必须确认 fullTextEligible。 */
    public static String booleanQuery(List<String> terms) {
        return terms.stream()
                .map(term -> term.replace("\\", "").replace("\"", ""))
                .filter(term -> term.codePointCount(0, term.length()) >= 2)
                .map(term -> "+\"" + term + "\"")
                .collect(Collectors.joining(" "));
    }

    /** LIKE 转义：\ → \\、% → \%、_ → \_。 */
    public static String escapeLike(String value) {
        return value.replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }

    /** 包含匹配模式：%转义后的词%。 */
    public static String containsPattern(String term) {
        return "%" + escapeLike(term) + "%";
    }

    /** 前缀匹配模式：转义后的词%。用于用户名 / 标签的「开头匹配优先」排序。 */
    public static String prefixPattern(String value) {
        return escapeLike(value) + "%";
    }

    /** 术语拼回一个字符串，用于用户 / 标签的精确匹配与前缀匹配排序。 */
    public static String joined(List<String> terms) {
        return String.join(" ", terms);
    }

    /** 每个术语的 LIKE 包含模式，顺序与 terms 一致。 */
    public static List<String> containsPatterns(List<String> terms) {
        List<String> patterns = new ArrayList<>(terms.size());
        for (String term : terms) {
            patterns.add(containsPattern(term));
        }
        return List.copyOf(patterns);
    }
}
