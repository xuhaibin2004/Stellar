package com.stellarloft.common.sensitive;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 敏感词匹配内核检查：空配置、大小写、子串、空白词条、多词、null 与空文本。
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
}
