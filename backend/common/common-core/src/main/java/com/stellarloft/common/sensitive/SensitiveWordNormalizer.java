package com.stellarloft.common.sensitive;

import java.text.Normalizer;
import java.util.Locale;

/**
 * 敏感词文本归一化器（纯 JDK，零框架依赖）。
 *
 * <p>匹配前必须把「词条」与「待检文本」送进同一条归一化流水线，否则两类绕过必然成立：
 * <ul>
 *   <li><b>全半角/兼容字符</b>：{@code "Ｓｐａｍ"}、{@code "２Ｂ"} 用 {@code String#contains}
 *       永远命中不了 {@code "spam"}、{@code "2b"}；</li>
 *   <li><b>零宽与不可见格式符</b>：在词中间插一个 {@code \u200B} 就能把 {@code "赌博"} 拆成
 *       {@code "赌\u200B博"}，肉眼与正则都看不出来。</li>
 * </ul>
 *
 * <p>归一化顺序固定为：NFKC → 剥离隐形符 → 小写。顺序不能换：NFKC 会把部分兼容字符
 * 展开成多个字符，先剥离再归一化会漏掉 NFKC 之后才出现的隐形符。
 *
 * <p><b>注意</b>：NFKC 可能改变长度（{@code "㍿"} 归一成 4 个字符），因此「归一化后长度」
 * 与「原文长度」是两个独立约束，入库校验必须两者都查（见 {@code SensitiveWordConstants}）。
 */
public final class SensitiveWordNormalizer {

    /**
     * 需要剥离的零宽与不可见格式符：零宽空格 / 零宽非连接符 / 零宽连接符 /
     * 词连接符 / 零宽不换行空格（BOM）/ 软连字符。
     */
    private static final char[] INVISIBLES = {
            '\u200B', '\u200C', '\u200D', '\u2060', '\uFEFF', '\u00AD'
    };

    private SensitiveWordNormalizer() {
    }

    /**
     * 归一化一段文本：NFKC → 剥离隐形符 → 小写。
     *
     * <p><b>不做 trim</b>：正文两侧的空白属于内容本身，{@code contains} 的子串语义本来就不受
     * 首尾空白影响；词条需要 trim 请用 {@link #normalizeWord(String)}。
     *
     * @param raw 原始文本，可为 {@code null}
     * @return 归一化结果；输入为 {@code null} 或空串时返回空串（调用方无需判空）
     */
    public static String normalize(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        String compat = Normalizer.normalize(raw, Normalizer.Form.NFKC);
        String stripped = stripInvisibles(compat);
        return stripped.toLowerCase(Locale.ROOT);
    }

    /**
     * 归一化一个「词条」：先 {@code trim()} 再走 {@link #normalize(String)}。
     *
     * <p>词条与正文的差别只在这里：词条两侧的空白是录入噪声，正文两侧的空白是内容本身。
     *
     * @param raw 原始词条，可为 {@code null}
     * @return 归一化词条；空白输入返回空串
     */
    public static String normalizeWord(String raw) {
        if (raw == null) {
            return "";
        }
        return normalize(raw.trim());
    }

    private static String stripInvisibles(String text) {
        int length = text.length();
        StringBuilder builder = null;
        for (int i = 0; i < length; i++) {
            char ch = text.charAt(i);
            if (!isInvisible(ch)) {
                if (builder != null) {
                    builder.append(ch);
                }
                continue;
            }
            if (builder == null) {
                builder = new StringBuilder(length);
                builder.append(text, 0, i);
            }
        }
        return builder == null ? text : builder.toString();
    }

    private static boolean isInvisible(char ch) {
        for (char invisible : INVISIBLES) {
            if (ch == invisible) {
                return true;
            }
        }
        return false;
    }
}
