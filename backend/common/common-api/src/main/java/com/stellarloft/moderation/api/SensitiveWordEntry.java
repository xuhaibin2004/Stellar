package com.stellarloft.moderation.api;

/**
 * 一条下发给消费端的有效敏感词规则（零框架依赖）。
 *
 * <p><b>只有两个分量，是刻意设计</b>：{@code normalizedWord} 与 {@code matchMode}。
 * 原始录入文本、分类、备注、操作人一律不下发——消费端只需要「拿什么去匹配、怎么匹配」，
 * 多带一个字段就多一条泄露路径（快照会经过 Feign 反序列化、可能被日志框架打印、
 * 可能被链路追踪采样）。
 *
 * <p>{@code normalizedWord} 必须已经是 NFKC + 去零宽 + 小写后的形态：归一化只在治理侧
 * 做一次，消费端直接编译进自动机，避免「各服务归一化实现不一致」导致的匹配差异。
 *
 * @param normalizedWord 归一化词条（非空，长度 ≤ {@link SensitiveWordConstants#MAX_WORD_LENGTH}）
 * @param matchMode      {@link SensitiveWordConstants#MATCH_MODE_CONTAINS} 或
 *                       {@link SensitiveWordConstants#MATCH_MODE_WHOLE_WORD}；非法值回退
 *                       {@code CONTAINS}（从严），而不是抛异常打挂反序列化
 */
public record SensitiveWordEntry(String normalizedWord, String matchMode) {

    public SensitiveWordEntry {
        if (normalizedWord == null || normalizedWord.isBlank()) {
            throw new IllegalArgumentException("敏感词条不能为空");
        }
        String canonicalMode = SensitiveWordConstants.canonicalMatchMode(matchMode);
        matchMode = canonicalMode == null ? SensitiveWordConstants.MATCH_MODE_CONTAINS : canonicalMode;
    }

    /** 便捷工厂：默认 {@code CONTAINS}（从严） */
    public static SensitiveWordEntry of(String normalizedWord) {
        return new SensitiveWordEntry(normalizedWord, SensitiveWordConstants.MATCH_MODE_CONTAINS);
    }

    /** 刻意不输出词条：本对象可能被日志或异常消息意外打印 */
    @Override
    public String toString() {
        return "SensitiveWordEntry[len=" + normalizedWord.length() + ", mode=" + matchMode + "]";
    }
}
