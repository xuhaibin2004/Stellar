package com.stellarloft.moderation.api;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 治理日志目标类型全集的契约约束。
 *
 * <p>后台日志已实际写入 REPORT / ANNOUNCEMENT / BOARD / TAG（举报、公告、板块、标签动作），
 * 按 target_type 筛选时若误用 {@code ReportTargetType.isValid} 会把这些合法值拦成 400——
 * 本全集必须逐字覆盖它们。
 */
class ModerationTargetTypeTest {

    @Test
    void coversEveryTargetTypeActuallyWrittenIntoModerationLog() {
        assertThat(ModerationTargetType.ALL).contains(
                ModerationTargetType.POST, ModerationTargetType.COMMENT,
                ModerationTargetType.QUESTION, ModerationTargetType.ANSWER,
                ModerationTargetType.USER, ModerationTargetType.MESSAGE,
                ModerationTargetType.ANSWER_COMMENT, ModerationTargetType.QUESTION_COMMENT,
                ModerationTargetType.REPORT, ModerationTargetType.ANNOUNCEMENT,
                ModerationTargetType.BOARD, ModerationTargetType.TAG,
                ModerationTargetType.BADGE, ModerationTargetType.LOG);
    }

    @Test
    void appealIsAValidTargetTypeThatFitsTheColumn() {
        // 用户申诉系统轮次：APPEAL_APPROVE/APPEAL_REJECT 落审计日志时 target_type=APPEAL，
        // 漏进 ALL 会让「按申诉类别筛治理日志」把这些合法记录拦成 400
        assertThat(ModerationTargetType.ALL).contains(ModerationTargetType.APPEAL);
        assertThat(ModerationTargetType.isValid(ModerationTargetType.APPEAL)).isTrue();
        assertThat(ModerationTargetType.APPEAL.length()).isLessThanOrEqualTo(16);
    }

    @Test
    void validatesMembersAndRejectsForeignValues() {
        for (String value : ModerationTargetType.ALL) {
            assertThat(ModerationTargetType.isValid(value)).as(value).isTrue();
        }
        assertThat(ModerationTargetType.isValid("POST")).isTrue();
        assertThat(ModerationTargetType.isValid("ANNOUNCEMENT")).isTrue();
        assertThat(ModerationTargetType.isValid("LOG")).isTrue();
        assertThat(ModerationTargetType.isValid(null)).isFalse();
        assertThat(ModerationTargetType.isValid("")).isFalse();
        assertThat(ModerationTargetType.isValid("post")).isFalse();
        assertThat(ModerationTargetType.isValid("GALLERY")).isFalse();
    }

    @Test
    void valuesFitTheTargetTypeColumnWidth() {
        // t_moderation_log.target_type 为 VARCHAR(16)，最长 QUESTION_COMMENT 恰 16
        for (String value : ModerationTargetType.ALL) {
            assertThat(value.length()).as(value).isLessThanOrEqualTo(16);
        }
        assertThat(ModerationTargetType.QUESTION_COMMENT.length()).isEqualTo(16);
    }

    @Test
    void logValuesAreDistinctFromReportableTargets() {
        // LOG / BADGE / REPORT 等治理对象不属于 8 类可举报目标，两套常量语义互不替代
        for (String value : List.of(ModerationTargetType.LOG, ModerationTargetType.BADGE,
                ModerationTargetType.ANNOUNCEMENT, ModerationTargetType.BOARD, ModerationTargetType.TAG,
                ModerationTargetType.SENSITIVE_WORD)) {
            assertThat(ReportTargetType.isValid(value)).as(value).isFalse();
        }
    }

    @Test
    void sensitiveWordIsAValidTargetTypeThatFitsTheColumn() {
        // 动态敏感词词库轮次：SENSITIVE_WORD 必须进 ALL，否则 AdminLogQuery 会把
        // 「按敏感词词库筛选日志」的合法请求拦成 400/10001
        assertThat(ModerationTargetType.ALL).contains(ModerationTargetType.SENSITIVE_WORD);
        assertThat(ModerationTargetType.isValid(ModerationTargetType.SENSITIVE_WORD)).isTrue();
        assertThat(ModerationTargetType.SENSITIVE_WORD.length()).isEqualTo(14);
        assertThat(ModerationTargetType.SENSITIVE_WORD.length()).isLessThanOrEqualTo(16);
        // 前缀推断出的裸 "SENSITIVE" 不是合法目标类型（这正是 targetTypeOf 必须特判的原因）
        assertThat(ModerationTargetType.isValid("SENSITIVE")).isFalse();
    }
}
