package com.stellarloft.common.sensitive;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Aho-Corasick 多模式匹配自动机（包级私有、不可变、纯 JDK）。
 *
 * <p><b>为什么需要它</b>：升级前 {@link SensitiveWordMatcher} 对每个词条各做一次
 * {@code String#contains}，复杂度是 {@code O(|文本| × 词条数)}。帖子正文上限 10 万字，
 * 词表到 5000 条时最坏情况是数亿次字符比较——单次发帖就能把 CPU 打满。
 * 本自动机把「词表规模」从单次校验的复杂度里彻底移除：构建 {@code O(Σ|词|)}，
 * 单次校验 {@code O(|文本|)}，与词表有多少条无关。
 *
 * <p><b>三个实现要点</b>：
 * <ol>
 *   <li>转移边用 {@code Map<Character, Integer>} 而不是 128 长度的 ASCII 数组：
 *       词条与正文都含中日韩字符与 emoji，按码点做索引是唯一正确的选择；</li>
 *   <li>命中模式用「字典后缀链（dictLink）」串联，而不是把父节点的输出整体复制进每个子节点：
 *       后者在 {@code a / aa / aaa / ...} 这类前缀链上会产生 {@code O(n²)} 的输出条目；</li>
 *   <li>每个模式只存 {@code length} 与 {@link MatchMode}，<b>不存词条文本</b>：
 *       命中只需要长度算区间，而「敏感词绝不外泄」要求内核不持有可被打印的原文。</li>
 * </ol>
 *
 * <p>本类不接受未归一化文本：{@link #matchesAny(String)} 的入参必须已经过
 * {@link SensitiveWordNormalizer#normalize(String)}，否则全半角/零宽绕过依然成立。
 * 归一化放在调用方（{@link SensitiveWordMatcher}）是为了让一段文本只归一化一次，
 * 而不是每个词条各归一化一次。
 */
final class AhoCorasickAutomaton {

    /** 节点转移表：下标即节点号，根为 0 */
    private final List<Map<Character, Integer>> transitions;
    /** 失配指针：fail[0] 恒为 0 */
    private final int[] fail;
    /** 字典后缀链：指向 fail 链上最近的「有输出」节点，0 表示没有 */
    private final int[] dictLink;
    /** 每个节点自身结束的模式下标（不含 fail 链上的） */
    private final int[][] outputs;
    /** 模式长度（字符数，用于算命中区间） */
    private final int[] patternLength;
    /** 模式匹配方式 */
    private final MatchMode[] patternMode;
    private final int patternCount;

    private AhoCorasickAutomaton(List<Map<Character, Integer>> transitions, int[] fail, int[] dictLink,
            int[][] outputs, int[] patternLength, MatchMode[] patternMode, int patternCount) {
        this.transitions = transitions;
        this.fail = fail;
        this.dictLink = dictLink;
        this.outputs = outputs;
        this.patternLength = patternLength;
        this.patternMode = patternMode;
        this.patternCount = patternCount;
    }

    /**
     * 由已归一化的规则集编译自动机。{@code null}、{@code null} 元素、空词条一律跳过。
     *
     * <p>重复词条不会报错（调用方可能传入「静态基线 ∪ 动态规则」的并集，重复是常态），
     * 但会在同一个节点上留下多个输出条目——语义上等价，只是多一次边界判定。
     */
    static AhoCorasickAutomaton compile(List<SensitiveWordRule> rules) {
        List<Map<Character, Integer>> transitions = new ArrayList<>();
        List<List<Integer>> own = new ArrayList<>();
        List<Integer> lengths = new ArrayList<>();
        List<MatchMode> modes = new ArrayList<>();
        transitions.add(new HashMap<>());
        own.add(new ArrayList<>());

        if (rules != null) {
            for (SensitiveWordRule rule : rules) {
                if (rule == null || rule.word().isEmpty()) {
                    continue;
                }
                String word = rule.word();
                int state = 0;
                for (int i = 0; i < word.length(); i++) {
                    char ch = word.charAt(i);
                    Integer next = transitions.get(state).get(ch);
                    if (next == null) {
                        next = transitions.size();
                        transitions.get(state).put(ch, next);
                        transitions.add(new HashMap<>());
                        own.add(new ArrayList<>());
                    }
                    state = next;
                }
                int patternIndex = lengths.size();
                lengths.add(word.length());
                modes.add(rule.matchMode());
                own.get(state).add(patternIndex);
            }
        }

        int nodeCount = transitions.size();
        int[] fail = new int[nodeCount];
        int[] dictLink = new int[nodeCount];
        Deque<Integer> queue = new ArrayDeque<>();
        // 根的直连子节点：失配回根，根自身没有输出（不存在空词条），故 dictLink 恒为 0
        for (int child : transitions.get(0).values()) {
            fail[child] = 0;
            queue.add(child);
        }
        while (!queue.isEmpty()) {
            int node = queue.poll();
            for (Map.Entry<Character, Integer> entry : transitions.get(node).entrySet()) {
                char ch = entry.getKey();
                int child = entry.getValue();
                int f = fail[node];
                while (f != 0 && !transitions.get(f).containsKey(ch)) {
                    f = fail[f];
                }
                Integer candidate = transitions.get(f).get(ch);
                int target = candidate != null && candidate != child ? candidate : 0;
                fail[child] = target;
                dictLink[child] = own.get(target).isEmpty() ? dictLink[target] : target;
                queue.add(child);
            }
        }

        int[][] outputs = new int[nodeCount][];
        for (int node = 0; node < nodeCount; node++) {
            List<Integer> nodeOutputs = own.get(node);
            int[] packed = new int[nodeOutputs.size()];
            for (int i = 0; i < packed.length; i++) {
                packed[i] = nodeOutputs.get(i);
            }
            outputs[node] = packed;
        }
        int[] patternLength = new int[lengths.size()];
        MatchMode[] patternMode = new MatchMode[modes.size()];
        for (int i = 0; i < patternLength.length; i++) {
            patternLength[i] = lengths.get(i);
            patternMode[i] = modes.get(i);
        }
        return new AhoCorasickAutomaton(transitions, fail, dictLink, outputs,
                patternLength, patternMode, lengths.size());
    }

    /** 词条数（含重复），仅供自检与测试断言 */
    int patternCount() {
        return patternCount;
    }

    /**
     * 单遍扫描判断文本是否命中任一模式（早退）。
     *
     * @param normalizedText 必须已归一化；{@code null} / 空串 / 无模式均返回 {@code false}
     */
    boolean matchesAny(String normalizedText) {
        if (patternCount == 0 || normalizedText == null || normalizedText.isEmpty()) {
            return false;
        }
        int length = normalizedText.length();
        int state = 0;
        for (int i = 0; i < length; i++) {
            char ch = normalizedText.charAt(i);
            while (state != 0 && !transitions.get(state).containsKey(ch)) {
                state = fail[state];
            }
            Integer next = transitions.get(state).get(ch);
            state = next == null ? 0 : next;
            if (matchesEndingHere(state, normalizedText, i)) {
                return true;
            }
        }
        return false;
    }

    /** 检查所有「结束于 endIndex」的模式：先本节点，再沿字典后缀链回溯 */
    private boolean matchesEndingHere(int state, String text, int endIndex) {
        int node = state;
        while (node != 0) {
            int[] patterns = outputs[node];
            for (int patternIndex : patterns) {
                if (isHit(patternIndex, text, endIndex)) {
                    return true;
                }
            }
            node = dictLink[node];
        }
        return false;
    }

    private boolean isHit(int patternIndex, String text, int endIndex) {
        if (patternMode[patternIndex] == MatchMode.CONTAINS) {
            return true;
        }
        int start = endIndex - patternLength[patternIndex] + 1;
        int end = endIndex + 1;
        return !isAsciiAlphaNumeric(text, start - 1) && !isAsciiAlphaNumeric(text, end);
    }

    /**
     * 词内字符判定：只有 ASCII 字母与数字算「词内」，中文、标点、空格都算边界。
     *
     * <p>越界返回 {@code false}（行首 / 行尾天然是边界），因此不必在调用处特判。
     */
    private static boolean isAsciiAlphaNumeric(String text, int index) {
        if (index < 0 || index >= text.length()) {
            return false;
        }
        char ch = text.charAt(index);
        return (ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z') || (ch >= '0' && ch <= '9');
    }
}
