package com.stellarloft.common.sensitive;

import java.util.Locale;

/**
 * 敏感词匹配模式（纯 JDK，零框架依赖）。
 *
 * <p>只有两种模式，选择标准是「这个词会不会误杀正常技术词」：
 * <ul>
 *   <li>{@link #CONTAINS}：任意子串命中。中文词（{@code "赌博"}）与长英文词
 *       （{@code "spam"}）用它，因为子串误杀概率极低。</li>
 *   <li>{@link #WHOLE_WORD}：仅当命中区间两侧都不是 ASCII 字母或数字时才算命中。
 *       这是短英文违禁词（{@code "av"}、{@code "ass"}）的唯一可用模式——
 *       {@code "av"} 用 {@code CONTAINS} 会连带误杀 {@code "Java"} / {@code "Maven"}，
 *       {@code "ass"} 会误杀 {@code "Class"} / {@code "Pass"}，
 *       而技术社区里这些词的出现频率远高于违禁场景。</li>
 * </ul>
 *
 * <p>边界判定只把 {@code [a-zA-Z0-9]} 视为「词内字符」：中文、日文、标点、空格都算边界，
 * 因此 {@code "免费av视频"} 仍会被 {@code WHOLE_WORD} 的 {@code "av"} 拦截——
 * 这是刻意的：中日韩文本没有空格分词，若把汉字也算词内字符，中文场景下该模式就失效了。
 *
 * <p>本枚举的 {@code name()} 与 {@code common-api} 的
 * {@code SensitiveWordConstants.MATCH_MODE_*} 字面值必须一致（两个模块互不依赖，
 * 由两侧各自的测试守着）；数据库列 {@code t_sensitive_word.match_mode} 存的就是这个字面值。
 */
public enum MatchMode {

    /** 子串包含（默认，从严） */
    CONTAINS,

    /** ASCII 整词边界匹配（防短英文词误杀技术术语） */
    WHOLE_WORD;

    /**
     * 由库中/契约里的字符串解析模式，未知或空值一律回退 {@link #CONTAINS}。
     *
     * <p>回退方向是「从严」而不是「放行」：脏数据（拼错、旧版本写入的值）按子串匹配处理，
     * 宁可多拦也不静默放宽。
     */
    public static MatchMode fromCode(String code) {
        if (code == null || code.isBlank()) {
            return CONTAINS;
        }
        String normalized = code.trim().toUpperCase(Locale.ROOT);
        for (MatchMode mode : values()) {
            if (mode.name().equals(normalized)) {
                return mode;
            }
        }
        return CONTAINS;
    }
}
