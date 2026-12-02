package com.stellarloft.moderation.api;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 举报目标类型的边界校验：{@code ALL} 是 {@code List.of(...)} 不可变集合，
 * 直接 {@code contains(null)} 会抛 NPE，必须先行判空。
 */
class ReportTargetTypeTest {

    @Test
    void acceptsAllEightSupportedTypes() {
        List<String> expected = List.of(ReportTargetType.POST, ReportTargetType.COMMENT,
                ReportTargetType.QUESTION, ReportTargetType.ANSWER, ReportTargetType.USER,
                ReportTargetType.MESSAGE, ReportTargetType.ANSWER_COMMENT,
                ReportTargetType.QUESTION_COMMENT);

        assertThat(ReportTargetType.ALL).containsExactlyElementsOf(expected);
        assertThat(ReportTargetType.ALL).hasSize(8);
        for (String type : expected) {
            assertThat(ReportTargetType.isValid(type)).as(type).isTrue();
        }
    }

    @Test
    void rejectsNullWithoutThrowingNpe() {
        assertThat(ReportTargetType.isValid(null)).isFalse();
    }

    @Test
    void rejectsUnknownAndLowercaseValues() {
        assertThat(ReportTargetType.isValid("POSTS")).isFalse();
        assertThat(ReportTargetType.isValid("post")).isFalse();
        assertThat(ReportTargetType.isValid("")).isFalse();
        assertThat(ReportTargetType.isValid(" ")).isFalse();
    }

    @Test
    void allTypesFitTheColumnWidth() {
        // t_report.target_type 为 VARCHAR(16)，QUESTION_COMMENT 恰好 16 字符
        for (String type : ReportTargetType.ALL) {
            assertThat(type.length()).as(type).isLessThanOrEqualTo(16);
        }
    }
}
