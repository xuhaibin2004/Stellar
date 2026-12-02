package com.stellarloft.common.sensitive;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 敏感词匹配内核检查：空配置、大小写、子串、空白词条、多词、null 与空文本，
 * 以及升级后的归一化（NFKC / 零宽）与 {@link MatchMode#WHOLE_WORD} 边界。
 *
 * <p>后两组不是「锦上添花」：升级前 {@code String#contains} 对全角 {@code "Ｓｐａｍ"}
 * 和零宽拆字 {@code "赌\u200B博"} 一律放行，这是可用的绕过手法。
 */
class SensitiveWordMatcherTest {

    @Test
    @DisplayName("空配置：永远不命中，词条数为 0")
    void emptyConfigAlwaysPasses() {
        SensitiveWordMatcher checker = new SensitiveWordMatcher("");
        assertThat(checker.wordCount()).isZero();
        assertThat(checker.contains("任意内容", " spam ")).isFalse();
    }

    @Test
    @DisplayName("null 配置等同空配置")
    void nullConfigAlwaysPasses() {
        assertThat(new SensitiveWordMatcher(null).wordCount()).isZero();
    }

    @Test
    @DisplayName("大小写不敏感：配置 Spam 命中 SPAM / spam / SpAm")
    void caseInsensitive() {
        SensitiveWordMatcher checker = new SensitiveWordMatcher("Spam");
        assertThat(checker.contains("SPAM")).isTrue();
        assertThat(checker.contains("spam")).isTrue();
        assertThat(checker.contains("SpAm")).isTrue();
        assertThat(checker.contains("正常内容")).isFalse();
    }

    @Test
    @DisplayName("子串匹配：词出现在长文本中间也命中")
    void substringMatch() {
        SensitiveWordMatcher checker = new SensitiveWordMatcher("赌博");
        assertThat(checker.contains("这是一段含赌博字样的正文")).isTrue();
        assertThat(checker.contains("这是一段正常正文")).isFalse();
    }

    @Test
    @DisplayName("词条 trim + 去空 + 去重：' a ,, ,A ,b ' → 2 个词条")
    void trimsAndDeduplicates() {
        SensitiveWordMatcher checker = new SensitiveWordMatcher(" a ,, ,A ,b ");
        assertThat(checker.wordCount()).isEqualTo(2);
        assertThat(checker.contains("xxaxx")).isTrue();
        assertThat(checker.contains("B")).isTrue();
        assertThat(checker.contains("c")).isFalse();
    }

    @Test
    @DisplayName("多词：任一命中即为 true")
    void multipleWords() {
        SensitiveWordMatcher checker = new SensitiveWordMatcher("广告,违规,敏感");
        assertThat(checker.contains("只有违规二字")).isTrue();
        assertThat(checker.contains("完全无关")).isFalse();
    }

    @Test
    @DisplayName("多字段：标题命中或正文命中都为 true")
    void multipleTextFields() {
        SensitiveWordMatcher checker = new SensitiveWordMatcher("违禁");
        assertThat(checker.contains("违禁标题", "正常正文")).isTrue();
        assertThat(checker.contains("正常标题", "正文里有违禁词")).isTrue();
        assertThat(checker.contains("正常标题", "正常正文")).isFalse();
    }

    @Test
    @DisplayName("null / 空文本与 null 数组：视为通过，不抛 NPE")
    void nullAndEmptyTextsPass() {
        SensitiveWordMatcher checker = new SensitiveWordMatcher("广告");
        assertThat(checker.contains((String) null)).isFalse();
        assertThat(checker.contains("")).isFalse();
        assertThat(checker.contains((String[]) null)).isFalse();
    }

    // ===== 归一化：全半角与零宽隐形符（升级前一律绕过） =====

    @Test
    @DisplayName("NFKC 归一：配置 spam 命中全角 Ｓｐａｍ，配置 2b 命中全角 ２Ｂ")
    void fullWidthVariantsAreNormalized() {
        SensitiveWordMatcher spam = new SensitiveWordMatcher("spam");
        assertThat(spam.contains("Ｓｐａｍ")).isTrue();
        assertThat(spam.contains("这是 ＳＰＡＭ 广告")).isTrue();

        SensitiveWordMatcher twoB = new SensitiveWordMatcher("2b");
        assertThat(twoB.contains("２Ｂ")).isTrue();
        assertThat(twoB.contains("２b")).isTrue();
    }

    @Test
    @DisplayName("零宽字符穿透：赌\\u200B博 仍命中「赌博」，词条内的零宽也被归一掉")
    void zeroWidthCharactersCannotSplitWords() {
        SensitiveWordMatcher checker = new SensitiveWordMatcher("赌博");
        assertThat(checker.contains("赌\u200B博")).isTrue();
        assertThat(checker.contains("赌\uFEFF博")).isTrue();
        assertThat(checker.contains("赌\u00AD博")).isTrue();
        assertThat(checker.contains("\u200D赌\u200C博\u2060")).isTrue();

        // 词条侧同样归一化：管理员录入时不小心带了零宽也不会变成「永不命中」的僵尸词
        SensitiveWordMatcher dirtyWord = new SensitiveWordMatcher("赌\u200B博");
        assertThat(dirtyWord.contains("赌博")).isTrue();
    }

    @Test
    @DisplayName("归一化不影响既有配置的判定结果（向后兼容）")
    void normalizationKeepsExistingBehaviour() {
        SensitiveWordMatcher checker = new SensitiveWordMatcher("广告,违规,敏感");
        assertThat(checker.wordCount()).isEqualTo(3);
        assertThat(checker.contains("这是一条广告")).isTrue();
        assertThat(checker.contains("完全无关")).isFalse();
    }

    // ===== WHOLE_WORD：短英文违禁词的防误杀边界 =====

    @Test
    @DisplayName("WHOLE_WORD：av 不误杀 Java / Maven，但拦得住 av! 与 免费av视频")
    void wholeWordModeProtectsTechnicalTerms() {
        SensitiveWordMatcher checker = new SensitiveWordMatcher("");
        assertThat(checker.updateDynamicRules(
                List.of(new SensitiveWordRule("av", MatchMode.WHOLE_WORD)), 1L)).isTrue();

        assertThat(checker.contains("Java")).isFalse();
        assertThat(checker.contains("Maven")).isFalse();
        assertThat(checker.contains("navy")).isFalse();
        assertThat(checker.contains("bad av link")).isTrue();
        assertThat(checker.contains("av!")).isTrue();
        assertThat(checker.contains("免费av视频")).isTrue();
    }
}
