package com.stellarloft.content.domain.service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 搜索摘要（纯函数）：
 * 1. 去掉围栏行（保留围栏内的代码文本）、行内代码反引号、图片 / 链接 URL、标题 / 列表 / 引用标记；
 *    刻意<b>保留</b>下划线，避免 my_var 被摘要改成 myvar。
 * 2. 空白折叠；取第一个命中词附近约 150 个 code point 的窗口，前后加省略号。
 * 3. 高亮区间是 <b>UTF-16 偏移</b>（Java String 索引 = 前端 String.slice 索引），end 为开区间。
 * 4. 最多 20 段，重叠 / 相邻区间合并；越界或非法区间直接丢弃。
 */
public final class SearchSnippet {

    static final int MAX_CODE_POINTS = 150;
    private static final int MAX_RANGES = 20;

    private SearchSnippet() {
    }

    public static Snippet of(String markdown, List<String> terms) {
        String text = toPlainText(markdown);
        if (text.isEmpty()) {
            return new Snippet("", List.of());
        }
        int total = text.codePointCount(0, text.length());
        if (total <= MAX_CODE_POINTS) {
            return new Snippet(text, highlightRanges(text, terms));
        }
        int match = firstMatch(text, terms);
        int matchCp = match < 0 ? 0 : text.codePointCount(0, match);
        int startCp = Math.max(0, matchCp - 40);
        int endCp = Math.min(total, startCp + MAX_CODE_POINTS);
        if (endCp - startCp < MAX_CODE_POINTS) {
            startCp = Math.max(0, endCp - MAX_CODE_POINTS);
        }
        String body = substringByCodePoints(text, startCp, endCp);
        String snippet = (startCp > 0 ? "…" : "") + body + (endCp < total ? "…" : "");
        return new Snippet(snippet, highlightRanges(snippet, terms));
    }

    /** 只做高亮，不做截断；供标题复用。 */
    public static List<Range> highlightRanges(String text, List<String> terms) {
        if (text == null || text.isEmpty() || terms == null || terms.isEmpty()) {
            return List.of();
        }
        List<Range> ranges = new ArrayList<>();
        for (String term : terms) {
            if (term == null || term.isEmpty() || term.length() > text.length()) {
                continue;
            }
            int from = 0;
            while (from + term.length() <= text.length()) {
                int index = indexOfIgnoreCase(text, term, from);
                if (index < 0) {
                    break;
                }
                ranges.add(new Range(index, index + term.length()));
                from = index + Character.charCount(text.codePointAt(index));
            }
        }
        ranges.sort(Comparator.comparingInt(Range::start).thenComparingInt(Range::end));
        List<Range> merged = new ArrayList<>();
        for (Range range : ranges) {
            if (merged.isEmpty()) {
                merged.add(range);
                continue;
            }
            Range last = merged.get(merged.size() - 1);
            if (range.start() <= last.end()) {
                merged.set(merged.size() - 1, new Range(last.start(), Math.max(last.end(), range.end())));
            } else {
                merged.add(range);
            }
        }
        return merged.size() > MAX_RANGES ? List.copyOf(merged.subList(0, MAX_RANGES)) : List.copyOf(merged);
    }

    public static String toPlainText(String markdown) {
        if (markdown == null || markdown.isBlank()) {
            return "";
        }
        String text = markdown;
        // 围栏行删掉，围栏内的代码文本保留（搜索命中代码时摘要要有内容）
        text = text.replaceAll("(?m)^[ \\t]*(```|~~~).*$", " ");
        // 行内代码反引号删掉，内容保留
        text = text.replaceAll("`+", "");
        text = text.replaceAll("!\\[([^\\]]*)\\]\\([^)]*\\)", "$1");
        text = text.replaceAll("\\[([^\\]]*)\\]\\([^)]*\\)", "$1");
        text = text.replaceAll("<https?://[^>\\s]+>", " ");
        StringBuilder builder = new StringBuilder();
        for (String rawLine : text.split("\\r?\\n")) {
            String line = rawLine.trim();
            if (line.isEmpty()) {
                continue;
            }
            String compact = line.replace(" ", "").replace("\t", "");
            if (compact.matches("[\\-*_]{3,}")) {
                continue;
            }
            line = line.replaceFirst("^#{1,6}\\s+", "");
            line = line.replaceFirst("^>+\\s?", "");
            line = line.replaceFirst("^[-*+]\\s+", "");
            line = line.replaceFirst("^\\d{1,9}[.)]\\s+", "");
            // 保留下划线（代码标识符）；只剥成对的强调标记与单星号
            line = line.replace("**", "").replace("__", "").replace("~~", "").replace("*", "");
            if (!line.isBlank()) {
                builder.append(line.trim()).append(' ');
            }
        }
        return builder.toString().replaceAll("\\s+", " ").trim();
    }

    private static int firstMatch(String text, List<String> terms) {
        int best = -1;
        for (String term : terms) {
            if (term == null || term.isEmpty() || term.length() > text.length()) {
                continue;
            }
            int index = indexOfIgnoreCase(text, term, 0);
            if (index >= 0 && (best < 0 || index < best)) {
                best = index;
            }
        }
        return best;
    }

    private static int indexOfIgnoreCase(String text, String term, int from) {
        for (int i = Math.max(0, from); i + term.length() <= text.length(); i++) {
            if (!Character.isLowSurrogate(text.charAt(i)) && matchesIgnoreCase(text, i, term)) {
                return i;
            }
        }
        return -1;
    }

    private static boolean matchesIgnoreCase(String text, int offset, String term) {
        int textIndex = offset;
        int termIndex = 0;
        while (termIndex < term.length()) {
            if (textIndex >= text.length()) {
                return false;
            }
            int textCodePoint = text.codePointAt(textIndex);
            int termCodePoint = term.codePointAt(termIndex);
            if (!equalsIgnoreCase(textCodePoint, termCodePoint)) {
                return false;
            }
            textIndex += Character.charCount(textCodePoint);
            termIndex += Character.charCount(termCodePoint);
        }
        return true;
    }

    private static boolean equalsIgnoreCase(int left, int right) {
        return left == right || Character.toLowerCase(Character.toUpperCase(left))
                == Character.toLowerCase(Character.toUpperCase(right));
    }

    private static String substringByCodePoints(String text, int startCp, int endCp) {
        int start = text.offsetByCodePoints(0, startCp);
        int end = text.offsetByCodePoints(0, endCp);
        return text.substring(start, end);
    }

    public record Snippet(String text, List<Range> highlights) {
    }

    public record Range(int start, int end) {
    }
}