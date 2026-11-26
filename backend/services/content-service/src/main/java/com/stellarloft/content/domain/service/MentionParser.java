package com.stellarloft.content.domain.service;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * @ 用户名解析器（纯静态，无依赖、无状态，可单测）。
 *
 * <p>唯一口径（前后端一致）：
 * <ul>
 *   <li>形式 {@code @} + {@code [a-zA-Z0-9_]{3,20}}；大小写不敏感，统一转小写返回</li>
 *   <li>{@code @} 前一个字符是 ASCII 字母 / 数字 / {@code _ . + - @ / \ %} 时不匹配
 *       （挡邮箱、URL、转义）；中文、空白、其它标点之后允许匹配</li>
 *   <li>后一个字符仍是用户名字符（字母 / 数字 / 下划线）时整段不匹配——21 位用户名不能被截成 20 位</li>
 *   <li>同一内容按首次出现顺序去重，最多 {@link #MAX_MENTIONS} 个</li>
 * </ul>
 *
 * <p>Markdown 正文额外屏蔽三类代码区域，屏蔽方式是把对应字符替换成空格：
 * 字符串长度与字符位置不变，正则的 {@code start()/end()} 与原文一致，便于测试与排查。
 * <ol>
 *   <li>围栏代码块：行首最多 3 个空格后 3 个以上反引号 / 波浪号；未闭合围栏吞掉到文末</li>
 *   <li>缩进代码行：行首 4 个空格或 1 个制表符开头的非空行，整行不解析</li>
 *   <li>行内代码：成对（长度相等）的反引号之间不解析；未闭合反引号按普通文本处理</li>
 * </ol>
 *
 * <p>评论是纯文本，没有代码块概念（{@code `@bob`} 里的 @ 照常解析），只走 {@link #extractPlainText(String)}。
 */
public final class MentionParser {

    /** 单条内容最多提醒的去重人数 */
    public static final int MAX_MENTIONS = 10;

    private static final Pattern MENTION = Pattern.compile("@([A-Za-z0-9_]{3,20})");

    private MentionParser() {
    }

    /** Markdown 正文（帖子 / 问题 / 回答）：先屏蔽代码，再提取 */
    public static List<String> extractMarkdown(String source) {
        if (source == null || source.isBlank()) {
            return List.of();
        }
        return extract(maskMarkdown(source));
    }

    /** 纯文本（评论）：不屏蔽任何代码，只做边界、长度、去重与上限判断 */
    public static List<String> extractPlainText(String source) {
        if (source == null || source.isBlank()) {
            return List.of();
        }
        return extract(source);
    }

    // ===== 提取 =====

    private static List<String> extract(String text) {
        LinkedHashSet<String> usernames = new LinkedHashSet<>();
        Matcher matcher = MENTION.matcher(text);
        while (usernames.size() < MAX_MENTIONS && matcher.find()) {
            int start = matcher.start();
            int end = matcher.end();
            if (start > 0 && isForbiddenBefore(text.charAt(start - 1))) {
                continue;
            }
            // 21 位用户名：正则只吃到 20 位，后一个字符仍是用户名字符 → 整段拒绝
            if (end < text.length() && isUsernameChar(text.charAt(end))) {
                continue;
            }
            usernames.add(matcher.group(1).toLowerCase(Locale.ROOT));
        }
        return List.copyOf(usernames);
    }

    private static boolean isForbiddenBefore(char c) {
        return isUsernameChar(c) || c == '.' || c == '+' || c == '-' || c == '@'
                || c == '/' || c == '\\' || c == '%';
    }

    private static boolean isUsernameChar(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                || (c >= '0' && c <= '9') || c == '_';
    }

    // ===== Markdown 代码屏蔽 =====

    /**
     * 逐行状态机处理围栏 / 缩进代码，再全局处理行内代码。
     * 屏蔽区域（含其中的 {@code @}）统一替换为空格，长度保持不变。
     */
    private static String maskMarkdown(String source) {
        char[] chars = source.toCharArray();
        boolean[] masked = new boolean[chars.length];

        char fenceChar = 0;
        int fenceLength = 0;
        int lineStart = 0;
        while (lineStart < chars.length) {
            int lineEnd = lineStart;
            while (lineEnd < chars.length && chars[lineEnd] != '\n') {
                lineEnd++;
            }
            if (fenceChar != 0) {
                // 围栏内：整行（含标记行）都不解析。
                // 必须先判断闭合再屏蔽——屏蔽会把反引号替换成空格，导致闭合行永远匹配不上。
                boolean closing = isClosingFence(chars, lineStart, lineEnd, fenceChar, fenceLength);
                maskRange(chars, masked, lineStart, lineEnd);
                if (closing) {
                    fenceChar = 0;
                    fenceLength = 0;
                }
            } else {
                int leading = countLeadingSpaces(chars, lineStart, lineEnd);
                // 4 个及以上前导空格是缩进代码，不是围栏（CommonMark 口径）
                int[] fence = leading < 4 ? fenceOpening(chars, lineStart + leading, lineEnd) : null;
                if (fence != null) {
                    fenceChar = (char) fence[0];
                    fenceLength = fence[1];
                    maskRange(chars, masked, lineStart, lineEnd);
                } else if (isIndentedCodeLine(chars, lineStart, lineEnd)) {
                    maskRange(chars, masked, lineStart, lineEnd);
                }
            }
            lineStart = lineEnd + 1;
        }

        maskInlineCode(chars, masked);
        return new String(chars);
    }

    /** 行内代码：一段长度 N 的反引号，遇到下一段长度同为 N 的反引号即闭合；未闭合不屏蔽 */
    private static void maskInlineCode(char[] chars, boolean[] masked) {
        int i = 0;
        while (i < chars.length) {
            if (masked[i] || chars[i] != '`') {
                i++;
                continue;
            }
            int openEnd = i;
            while (openEnd < chars.length && !masked[openEnd] && chars[openEnd] == '`') {
                openEnd++;
            }
            int runLength = openEnd - i;
            int closingStart = -1;
            for (int j = openEnd; j < chars.length; ) {
                if (masked[j] || chars[j] != '`') {
                    j++;
                    continue;
                }
                int runEnd = j;
                while (runEnd < chars.length && !masked[runEnd] && chars[runEnd] == '`') {
                    runEnd++;
                }
                if (runEnd - j == runLength) {
                    closingStart = j;
                    break;
                }
                j = runEnd;
            }
            if (closingStart < 0) {
                // 未闭合：不构成行内代码，按普通文本继续扫描
                i = openEnd;
                continue;
            }
            int closingEnd = closingStart + runLength;
            for (int k = i; k < closingEnd; k++) {
                chars[k] = ' ';
                masked[k] = true;
            }
            i = closingEnd;
        }
    }

    /** 行首最多 3 个空格后，3 个以上同字符（反引号 / 波浪号）视为围栏开始 */
    private static int[] fenceOpening(char[] chars, int from, int lineEnd) {
        if (from >= lineEnd || (chars[from] != '`' && chars[from] != '~')) {
            return null;
        }
        char fence = chars[from];
        int length = 0;
        int i = from;
        while (i < lineEnd && chars[i] == fence) {
            length++;
            i++;
        }
        return length >= 3 ? new int[]{fence, length} : null;
    }

    /** 闭合行：最多 3 个前导空格，同字符连续长度不短于开头，其后只允许空白 */
    private static boolean isClosingFence(char[] chars, int lineStart, int lineEnd,
                                          char fenceChar, int fenceLength) {
        int i = lineStart;
        int spaces = 0;
        while (i < lineEnd && chars[i] == ' ' && spaces < 4) {
            spaces++;
            i++;
        }
        if (spaces > 3) {
            return false;
        }
        int length = 0;
        while (i < lineEnd && chars[i] == fenceChar) {
            length++;
            i++;
        }
        if (length < fenceLength) {
            return false;
        }
        for (int j = i; j < lineEnd; j++) {
            if (!isLineWhitespace(chars[j])) {
                return false;
            }
        }
        return true;
    }

    /** 行首 4 个空格或 1 个制表符，且该行不是纯空白行 */
    private static boolean isIndentedCodeLine(char[] chars, int lineStart, int lineEnd) {
        if (lineStart >= lineEnd) {
            return false;
        }
        boolean indented = chars[lineStart] == '\t';
        if (!indented && chars[lineStart] == ' ') {
            int spaces = 0;
            int i = lineStart;
            while (i < lineEnd && chars[i] == ' ') {
                spaces++;
                i++;
            }
            indented = spaces >= 4;
        }
        if (!indented) {
            return false;
        }
        for (int i = lineStart; i < lineEnd; i++) {
            if (!isLineWhitespace(chars[i])) {
                return true;
            }
        }
        return false;
    }

    private static int countLeadingSpaces(char[] chars, int lineStart, int lineEnd) {
        int count = 0;
        int i = lineStart;
        while (i < lineEnd && chars[i] == ' ' && count < 4) {
            count++;
            i++;
        }
        return count;
    }

    private static boolean isLineWhitespace(char c) {
        return c == ' ' || c == '\t' || c == '\r';
    }

    private static void maskRange(char[] chars, boolean[] masked, int from, int to) {
        for (int i = from; i < to; i++) {
            chars[i] = ' ';
            masked[i] = true;
        }
    }
}