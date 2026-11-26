package com.stellarloft.common.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SqlLikeSupportTest {

    @Test
    @DisplayName("剥离 %、_、\\ 通配符，保留普通字符")
    void stripsWildcards() {
        assertThat(SqlLikeSupport.stripWildcards("100%增长")).isEqualTo("100增长");
        assertThat(SqlLikeSupport.stripWildcards("spring_boot")).isEqualTo("springboot");
        assertThat(SqlLikeSupport.stripWildcards("a\\b")).isEqualTo("ab");
        assertThat(SqlLikeSupport.stripWildcards("Java 17")).isEqualTo("Java 17");
    }

    @Test
    @DisplayName("纯通配符关键词清洗后为空字符串")
    void pureWildcardsBecomeEmpty() {
        assertThat(SqlLikeSupport.stripWildcards("%")).isEmpty();
        assertThat(SqlLikeSupport.stripWildcards("_%_")).isEmpty();
        assertThat(SqlLikeSupport.stripWildcards("\\\\")).isEmpty();
    }

    @Test
    @DisplayName("空白输入返回空字符串")
    void blankInputBecomesEmpty() {
        assertThat(SqlLikeSupport.stripWildcards(null)).isEmpty();
        assertThat(SqlLikeSupport.stripWildcards("   ")).isEmpty();
        assertThat(SqlLikeSupport.stripWildcards("")).isEmpty();
    }

    @Test
    @DisplayName("首尾空白被去除，内部空白保留")
    void trimsEnds() {
        assertThat(SqlLikeSupport.stripWildcards("  Spring Boot % ")).isEqualTo("Spring Boot");
    }
}
