package com.stellarloft.governance.map;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 治理域统计 Mapper 的库边界门禁（垂直拆分 Phase 4）。
 *
 * <p>两层断言：
 * <ol>
 *   <li><b>只读</b>：每个方法必须是 {@code @Select}，SQL 里不得出现写语句；</li>
 *   <li><b>只碰本域表</b>：SQL 中出现的每一个 {@code t_*} 表名都必须在治理域白名单内
 *       （{@code t_report} / {@code t_moderation_log} / {@code t_announcement} /
 *       {@code t_announcement_read} / {@code t_sensitive_word} / {@code t_appeal}）。</li>
 * </ol>
 *
 * <p>第二条是本轮拆分的硬约束：同库共连时代码靠「只读」自我约束就够，拆库后
 * 「读了别人的表」会直接变成线上 500，必须在构建期拦住。
 */
class StatisticsMapperBoundaryTest {

    /**
     * 治理域白名单。
     *
     * <p>这份清单和 Phase 5 的 {@code V1__init_governance.sql} 表清单是同一份事实，
     * 任何新增表要么进这里、要么不许被统计 Mapper 读。
     */
    private static final Set<String> GOVERNANCE_TABLES = Set.of(
            "t_report", "t_moderation_log", "t_announcement", "t_announcement_read",
            "t_sensitive_word", "t_appeal");

    /** 拆分前统计 Mapper 直查过的外部域表（用于反向断言：一个都不许残留） */
    private static final List<String> EXTERNAL_TABLES_FORMERLY_READ = List.of(
            "t_user", "t_account_token", "t_account_export",
            "t_post", "t_question", "t_answer",
            "t_comment", "t_answer_comment", "t_question_comment",
            "t_post_view_daily", "t_question_view_daily",
            "t_answer_vote", "t_question_comment_vote", "t_comment_vote", "t_answer_comment_vote",
            "t_post_like", "t_post_favorite",
            "t_email_outbox", "t_email_suppression");

    private static final Pattern TABLE_REFERENCE = Pattern.compile("\\bt_[a-z0-9_]+\\b");

    @Test
    @DisplayName("statistics Mapper 的每条语句都是只读 @Select")
    void everyStatementIsReadOnlySelect() {
        for (Method method : StatisticsMapper.class.getDeclaredMethods()) {
            if (method.isDefault() || method.isSynthetic()) {
                continue;
            }
            assertThat(method.isAnnotationPresent(Select.class))
                    .as("%s 必须使用 @Select", method.getName())
                    .isTrue();
            assertThat(method.isAnnotationPresent(Insert.class)
                    || method.isAnnotationPresent(Update.class)
                    || method.isAnnotationPresent(Delete.class))
                    .as("%s 不得包含写语句", method.getName())
                    .isFalse();
            String sql = sqlOf(method);
            assertThat(sql)
                    .as("%s 的 SQL 不得包含写语句", method.getName())
                    .doesNotContain("INSERT ", "UPDATE ", "DELETE ", "ALTER ", "DROP ", "TRUNCATE ");
        }
    }

    @Test
    @DisplayName("statistics Mapper 只允许读治理域白名单表")
    void everyReferencedTableBelongsToGovernanceDomain() {
        Set<String> referenced = new TreeSet<>();
        for (Method method : StatisticsMapper.class.getDeclaredMethods()) {
            if (method.isDefault() || method.isSynthetic()) {
                continue;
            }
            Matcher matcher = TABLE_REFERENCE.matcher(sqlOf(method));
            while (matcher.find()) {
                referenced.add(matcher.group());
            }
        }
        assertThat(referenced)
                .as("统计 Mapper 至少要读 t_report / t_moderation_log，扫描为空说明反射取 SQL 失败后空转通过")
                .isNotEmpty();
        assertThat(referenced)
                .as("统计 Mapper 出现了治理域之外的库表，拆库后会直接 500：%s", referenced)
                .allMatch(GOVERNANCE_TABLES::contains);
    }

    @Test
    @DisplayName("拆分前的 19 张外部域表一个都不许残留")
    void noFormerlyReadExternalTableSurvives() {
        StringBuilder allSql = new StringBuilder();
        for (Method method : StatisticsMapper.class.getDeclaredMethods()) {
            if (method.isDefault() || method.isSynthetic()) {
                continue;
            }
            allSql.append(sqlOf(method)).append('\n');
        }
        String sql = allSql.toString().toLowerCase(Locale.ROOT);
        for (String external : EXTERNAL_TABLES_FORMERLY_READ) {
            assertThat(Pattern.compile("\\b" + external + "\\b").matcher(sql).find())
                    .as("统计 Mapper 仍直查外部域表 %s（应为：走 /internal/statistics 聚合）", external)
                    .isFalse();
        }
    }

    private static String sqlOf(Method method) {
        return String.join("\n", method.getAnnotation(Select.class).value()).toLowerCase(Locale.ROOT);
    }
}
