package com.stellarloft.common.util;

/**
 * Markdown 摘要生成（纯函数，便于单测）：
 * 1. 去掉围栏代码块（``` 与 ~~~）与行内代码内容
 * 2. 去掉图片与链接的 URL，保留链接文字
 * 3. 去掉标题/列表/引用/强调/分隔线等标记符号
 * 4. 空白折叠为单个空格
 * 5. 截断到 180 个字符（按 code point，避免截断 emoji），超出追加 …
 */
public final class MarkdownSummary {

    /** 摘要最大长度（code point 数） */
    static final int MAX_CODE_POINTS = 180;

    private static final String ELLIPSIS = "…";

    private MarkdownSummary() {
    }

    /**
     * 从 Markdown 原文生成纯文本摘要。
     *
     * @param markdown Markdown 原文（可空，草稿允许空正文）
     * @return 纯文本摘要，最多 180 个字符（不含省略号）
     */
    public static String of(String markdown) {
        if (markdown == null || markdown.isBlank()) {
            return "";
        }
        String text = markdown;

        // 1) 成对围栏代码块整体移除（允许缩进；``` 或 ~~~ 开始/结束）
        text = text.replaceAll("(?ms)^[ \\t]*(```|~~~).*?^[ \\t]*\\1[ \\t]*$", " ");
        // 未闭合的围栏：从围栏行删到结尾
        text = text.replaceAll("(?ms)^[ \\t]*(```|~~~).*$", " ");
        // 行内代码：内容一并移除
        text = text.replaceAll("`+[^`]*`+", " ");

        // 2) 图片 ![alt](url) → 保留 alt（通常为空，即整段消失）；链接 [text](url) → 保留 text
        text = text.replaceAll("!\\[([^\\]]*)\\]\\([^)]*\\)", "$1");
        text = text.replaceAll("\\[([^\\]]*)\\]\\([^)]*\\)", "$1");
        // 自动链接 <https://…> 删除
        text = text.replaceAll("<https?://[^>\\s]+>", " ");

        // 3) 逐行去掉块级与行内标记，非空行拼为一段
        StringBuilder builder = new StringBuilder();
        for (String rawLine : text.split("\\r?\\n")) {
            String line = rawLine.trim();
            if (line.isEmpty()) {
                continue;
            }
            // 分隔线：仅由 - * _ 组成且至少 3 个（如 ---、***、_ _ _）
            String compact = line.replace(" ", "").replace("\t", "");
            if (compact.matches("[\\-*_]{3,}")) {
                continue;
            }
            line = line.replaceFirst("^#{1,6}\\s+", "");      // 标题 #
            line = line.replaceFirst("^>+\\s?", "");           // 引用 >
            line = line.replaceFirst("^[-*+]\\s+", "");        // 无序列表
            line = line.replaceFirst("^\\d{1,9}[.)]\\s+", ""); // 有序列表
            // 强调标记（**、__、~~、单个 * / _）：摘要中不做区分，统一剥离
            line = line.replace("**", "").replace("__", "").replace("~~", "")
                    .replace("*", "").replace("_", "");
            if (!line.isBlank()) {
                builder.append(line.trim()).append(' ');
            }
        }

        // 4) 空白折叠为单个空格
        String joined = builder.toString().replaceAll("\\s+", " ").trim();
        return truncate(joined);
    }

    /** 5) 按 code point 截断，避免把 emoji 截成半个代理对 */
    private static String truncate(String text) {
        int[] codePoints = text.codePoints().toArray();
        if (codePoints.length <= MAX_CODE_POINTS) {
            return text;
        }
        return new String(codePoints, 0, MAX_CODE_POINTS) + ELLIPSIS;
    }
}
