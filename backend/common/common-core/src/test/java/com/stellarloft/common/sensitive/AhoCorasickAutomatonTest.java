package com.stellarloft.common.sensitive;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 自动机内部行为检查（包级私有类，测试与主源码同包）。
 *
 * <p>重点覆盖「只有真正实现 Aho-Corasick 才会对」的两处：失配链上的<b>字典后缀命中</b>
 * （{@code "ushers"} 要能命中 {@code "he"} / {@code "she"} / {@code "hers"} 三条）
 * 与前缀链上的输出归属（{@code a / aa / aaa} 不能互相吞掉）。
 */
class AhoCorasickAutomatonTest {

    @Test
    @DisplayName("空规则集：任何文本都不命中")
    void emptyRuleSetNeverMatches() {
        AhoCorasickAutomaton automaton = AhoCorasickAutomaton.compile(List.of());
        assertThat(automaton.patternCount()).isZero();
        assertThat(automaton.matchesAny("任意内容 spam")).isFalse();
        assertThat(automaton.matchesAny("")).isFalse();
        assertThat(automaton.matchesAny(null)).isFalse();
        // null 元素与 null 集合同样不能抛异常
        assertThat(AhoCorasickAutomaton.compile(null).matchesAny("x")).isFalse();
        List<SensitiveWordRule> withNull = new ArrayList<>();
        withNull.add(null);
        assertThat(AhoCorasickAutomaton.compile(withNull).patternCount()).isZero();
    }

    @Test
    @DisplayName("单词命中：出现在长文本中间也算")
    void singlePatternMatchesInsideText() {
        AhoCorasickAutomaton automaton = compile(rule("赌博"));
        assertThat(automaton.matchesAny("这是一段含赌博字样的正文")).isTrue();
        assertThat(automaton.matchesAny("这是一段正常正文")).isFalse();
    }

    @Test
    @DisplayName("字典后缀链：ushers 同时命中 he / she / hers")
    void suffixChainFindsAllPatternsEndingAtSamePosition() {
        // 只保留 he 时，ushers 里的 "he" 必须靠失配链才能找到（它不在根的最长路径上）
        assertThat(compile(rule("he")).matchesAny("ushers")).isTrue();
        assertThat(compile(rule("she")).matchesAny("ushers")).isTrue();
        assertThat(compile(rule("hers")).matchesAny("ushers")).isTrue();
        assertThat(compile(rule("his")).matchesAny("ushers")).isFalse();
    }

    @Test
    @DisplayName("前缀链 a / aa / aaa：各层输出互不吞掉，重复词条也不会误判")
    void prefixChainKeepsEveryPattern() {
        AhoCorasickAutomaton automaton = AhoCorasickAutomaton.compile(
                List.of(rule("a"), rule("aa"), rule("aaa")));
        assertThat(automaton.patternCount()).isEqualTo(3);
        assertThat(automaton.matchesAny("a")).isTrue();
        assertThat(automaton.matchesAny("aa")).isTrue();
        assertThat(automaton.matchesAny("aaa")).isTrue();
        assertThat(automaton.matchesAny("b")).isFalse();

        // 重复词条：语义等价（多一次边界判定），不应报错或改变结果
        AhoCorasickAutomaton duplicated = AhoCorasickAutomaton.compile(List.of(rule("aa"), rule("aa")));
        assertThat(duplicated.patternCount()).isEqualTo(2);
        assertThat(duplicated.matchesAny("aa")).isTrue();
    }

    @Test
    @DisplayName("WHOLE_WORD 边界：Java / navy 不命中 av，av! 与 免费av视频 命中")
    void wholeWordModeRespectsAsciiBoundaries() {
        AhoCorasickAutomaton automaton = compile(rule("av", MatchMode.WHOLE_WORD));

        assertThat(automaton.matchesAny("av")).isTrue();
        assertThat(automaton.matchesAny("av!")).isTrue();
        assertThat(automaton.matchesAny("bad av link")).isTrue();
        assertThat(automaton.matchesAny("免费av视频")).isTrue();

        assertThat(automaton.matchesAny("java")).isFalse();
        assertThat(automaton.matchesAny("maven")).isFalse();
        assertThat(automaton.matchesAny("navy")).isFalse();
        assertThat(automaton.matchesAny("av1")).isFalse();
        assertThat(automaton.matchesAny("1av")).isFalse();
    }

    @Test
    @DisplayName("WHOLE_WORD 对中文词：汉字算边界，因此中文语境下仍然有效")
    void wholeWordModeStillWorksForCjkText() {
        AhoCorasickAutomaton automaton = compile(rule("av", MatchMode.WHOLE_WORD));
        // 前后都是汉字：汉字不算「词内字符」，边界成立
        assertThat(automaton.matchesAny("看av吗")).isTrue();
        // 前后都是 ASCII 字母数字：边界不成立
        assertThat(automaton.matchesAny("kavlar")).isFalse();
    }

    @Test
    @DisplayName("CONTAINS 与 WHOLE_WORD 混用：各自按自己的模式判定")
    void mixedModesCoexist() {
        AhoCorasickAutomaton automaton = AhoCorasickAutomaton.compile(
                List.of(rule("av", MatchMode.WHOLE_WORD), rule("spam")));

        assertThat(automaton.matchesAny("java")).isFalse();
        // CONTAINS 词条仍是子串语义
        assertThat(automaton.matchesAny("spammer")).isTrue();
        assertThat(automaton.matchesAny("free av here")).isTrue();
    }

    // ===== 夹具 =====

    private static AhoCorasickAutomaton compile(SensitiveWordRule rule) {
        return AhoCorasickAutomaton.compile(List.of(rule));
    }

    private static SensitiveWordRule rule(String word) {
        return SensitiveWordRule.of(word);
    }

    private static SensitiveWordRule rule(String word, MatchMode mode) {
        return new SensitiveWordRule(word, mode);
    }
}
