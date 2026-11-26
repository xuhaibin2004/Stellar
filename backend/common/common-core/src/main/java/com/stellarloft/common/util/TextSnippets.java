package com.stellarloft.common.util;

/**
 * 文本快照截断（举报工单的 target_title 用）。
 *
 * <p>按 code point 截断而不是 char，避免把 emoji 截成半个代理对；
 * 空白折叠为单个空格，超出长度追加省略号。与 content.support.MarkdownSummary 的口径一致，
 * 但长度可指定且不做 Markdown 解析（评论是纯文本，不需要）。
 */
public final class TextSnippets {

    /** 举报快照里评论 / 回答片段的长度上限 */
    public static final int REPORT_SNIPPET_LENGTH = 80;

    private TextSnippets() {
    }

    /**
     * @param text          原文（可空）
     * @param maxCodePoints 最大 code point 数（不含省略号）
     * @return 折叠空白后的快照；null / 空白返回空串
     */
    public static String of(String text, int maxCodePoints) {
        if (text == null || text.isBlank()) {
            return "";
        }
        String normalized = text.replaceAll("\\s+", " ").trim();
        int[] codePoints = normalized.codePoints().toArray();
        if (codePoints.length <= maxCodePoints) {
            return normalized;
        }
        return new String(codePoints, 0, maxCodePoints) + "…";
    }
}
