package com.stellarloft.common.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** 共享邮箱脱敏工具：保留首字符与域名，异常形态整体隐藏。 */
class MailMaskTest {

    @Test
    @DisplayName("正常邮箱：d***@example.com")
    void normalEmail() {
        assertThat(MailMask.maskEmail("dev@example.com")).isEqualTo("d***@example.com");
    }

    @Test
    @DisplayName("local 只有一个字符：*@example.com")
    void singleCharLocal() {
        assertThat(MailMask.maskEmail("d@example.com")).isEqualTo("*@example.com");
    }

    @Test
    @DisplayName("没有 @ 时整体隐藏为 ***")
    void withoutAt() {
        assertThat(MailMask.maskEmail("not-an-email")).isEqualTo("***");
    }

    @Test
    @DisplayName("@ 在首位时整体隐藏为 ***")
    void atAtStart() {
        assertThat(MailMask.maskEmail("@example.com")).isEqualTo("***");
    }

    @Test
    @DisplayName("null / 空白返回空串")
    void nullAndBlank() {
        assertThat(MailMask.maskEmail(null)).isEmpty();
        assertThat(MailMask.maskEmail("   ")).isEmpty();
    }
}
