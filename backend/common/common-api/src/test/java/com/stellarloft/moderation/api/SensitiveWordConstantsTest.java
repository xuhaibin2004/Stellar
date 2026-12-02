package com.stellarloft.moderation.api;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 动态敏感词词库常量的契约约束。
 *
 * <p>这些字面值同时被治理侧入库校验、消费端快照反序列化与后台筛选使用，
 * 一旦与 {@code common-core} 的 {@code MatchMode#name()} 或 DDL 列宽脱节，
 * 症状是「后台能存、线上不拦」或「截断报 500」，都不是编译期能发现的。
 */
class SensitiveWordConstantsTest {

    @Test
    void matchModeLiteralsAlignWithCoreEnumNames() {
        // common-api 不能依赖 common-core（契约层只允许 JDK），因此靠字面值对齐：
        // core 侧的 MatchMode 枚举名必须逐字等于这里的两个常量
        assertThat(SensitiveWordConstants.MATCH_MODE_CONTAINS).isEqualTo("CONTAINS");
        assertThat(SensitiveWordConstants.MATCH_MODE_WHOLE_WORD).isEqualTo("WHOLE_WORD");
        assertThat(SensitiveWordConstants.MATCH_MODES)
                .containsExactly(SensitiveWordConstants.MATCH_MODE_CONTAINS,
                        SensitiveWordConstants.MATCH_MODE_WHOLE_WORD);
    }

    @Test
    void categoryLiteralsFitTheColumnWidth() {
        // t_sensitive_word.category 为 VARCHAR(24)
        assertThat(SensitiveWordConstants.CATEGORIES).hasSize(6)
                .containsExactly(SensitiveWordConstants.CATEGORY_ABUSE,
                        SensitiveWordConstants.CATEGORY_PORNOGRAPHY,
                        SensitiveWordConstants.CATEGORY_ILLEGAL,
                        SensitiveWordConstants.CATEGORY_ADVERTISEMENT,
                        SensitiveWordConstants.CATEGORY_SPAM,
                        SensitiveWordConstants.CATEGORY_OTHER);
        for (String category : SensitiveWordConstants.CATEGORIES) {
            assertThat(category.length()).as(category).isLessThanOrEqualTo(24);
            assertThat(SensitiveWordConstants.isValidCategory(category)).as(category).isTrue();
        }
        // t_sensitive_word.match_mode 为 VARCHAR(16)
        for (String mode : SensitiveWordConstants.MATCH_MODES) {
            assertThat(mode.length()).as(mode).isLessThanOrEqualTo(16);
            assertThat(SensitiveWordConstants.isValidMatchMode(mode)).as(mode).isTrue();
        }
    }

    @Test
    void canonicalisesCaseAndWhitespaceSoRowsStayQueryable() {
        // 存进 'abuse' 的行在「分类 = ABUSE」的筛选里会凭空消失，因此入库必须写归一化值
        assertThat(SensitiveWordConstants.canonicalCategory(" abuse ")).isEqualTo("ABUSE");
        assertThat(SensitiveWordConstants.canonicalCategory("Spam")).isEqualTo("SPAM");
        assertThat(SensitiveWordConstants.canonicalMatchMode("whole_word")).isEqualTo("WHOLE_WORD");
        assertThat(SensitiveWordConstants.canonicalMatchMode(" Contains ")).isEqualTo("CONTAINS");
    }

    @Test
    void rejectsUnknownOrMissingValues() {
        assertThat(SensitiveWordConstants.canonicalCategory(null)).isNull();
        assertThat(SensitiveWordConstants.canonicalCategory("")).isNull();
        assertThat(SensitiveWordConstants.canonicalCategory("VIOLENCE")).isNull();
        assertThat(SensitiveWordConstants.isValidCategory("abuse ")).isTrue();
        assertThat(SensitiveWordConstants.isValidCategory(null)).isFalse();

        assertThat(SensitiveWordConstants.canonicalMatchMode(null)).isNull();
        assertThat(SensitiveWordConstants.canonicalMatchMode("REGEX")).isNull();
        assertThat(SensitiveWordConstants.isValidMatchMode("WHOLE-WORD")).isFalse();
    }

    @Test
    void limitsMatchTheDatabaseAndApiContracts() {
        // 与 V53 DDL 的列宽 / 后台接口的分页与批量上限一一对应，改动必须同步
        assertThat(SensitiveWordConstants.MAX_WORD_LENGTH).isEqualTo(64);
        assertThat(SensitiveWordConstants.MAX_REMARK_LENGTH).isEqualTo(200);
        assertThat(SensitiveWordConstants.MAX_BATCH_IMPORT).isEqualTo(500);
        assertThat(SensitiveWordConstants.MAX_BATCH_STATUS).isEqualTo(200);
    }

    @Test
    void syncChannelIsNamespacedAndCarriesNoPayloadByDesign() {
        assertThat(SensitiveWordConstants.REDIS_SYNC_CHANNEL).isEqualTo("stellar:sensitive-words:reload");
        // 频道名里带 stellar 前缀，避免与其它业务频道（stellar:sse:push 等）撞名
        assertThat(SensitiveWordConstants.REDIS_SYNC_CHANNEL).startsWith("stellar:");
    }
}
