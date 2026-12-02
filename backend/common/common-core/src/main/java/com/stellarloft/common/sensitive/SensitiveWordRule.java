package com.stellarloft.common.sensitive;

/**
 * 一条已归一化的敏感词规则（纯 JDK，零框架依赖）。
 *
 * <p>{@link #word()} <b>永远是归一化后的词条</b>（NFKC + 去零宽 + 小写），原始录入文本不保留：
 * 匹配只需要归一化形态，而原始文本属于「管理员录入内容」，不该被内核带着到处跑
 * （本类的 {@code toString()} 已被覆写为不输出词条，防止误打进日志）。
 *
 * <p>词条在构造期就完成归一化与空值校验，因此内核里任何一处拿到 {@code SensitiveWordRule}
 * 都可以直接信任它的 {@code word()} 非空、已小写、无隐形符。
 */
public record SensitiveWordRule(String word, MatchMode matchMode) {

    public SensitiveWordRule {
        String normalized = SensitiveWordNormalizer.normalizeWord(word);
        if (normalized.isEmpty()) {
            throw new IllegalArgumentException("敏感词条归一化后不能为空");
        }
        word = normalized;
        matchMode = matchMode == null ? MatchMode.CONTAINS : matchMode;
    }

    /** 便捷工厂：默认 {@link MatchMode#CONTAINS}（从严） */
    public static SensitiveWordRule of(String word) {
        return new SensitiveWordRule(word, MatchMode.CONTAINS);
    }

    /**
     * 刻意不含词条：本对象可能被日志框架、异常消息、调试器意外打印，
     * 而「敏感词绝不外泄」是硬红线。只暴露长度与模式。
     */
    @Override
    public String toString() {
        return "SensitiveWordRule[len=" + word.length() + ", mode=" + matchMode + "]";
    }
}
