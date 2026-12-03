package com.stellarloft.moderation.api;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 到期自动解除动作常量的契约约束。
 *
 * <p>这些断言不是形式主义：{@code targetTypeOf} 靠「首个下划线前缀」推目标类型，
 * {@code resolveFilter("USER")} 靠 {@code USER_ACTIONS} 决定后台「用户类」筛选结果——
 * 新动作漏进列表就会在后台凭空消失。
 */
class ModerationActionTest {

    @Test
    void autoActionsBelongToUserCategoryAndResolveToUserTargetType() {
        for (String action : List.of(ModerationAction.USER_AUTO_UNBAN, ModerationAction.USER_AUTO_UNMUTE)) {
            assertThat(ModerationAction.USER_ACTIONS).as(action).contains(action);
            assertThat(ModerationAction.targetTypeOf(action)).as(action).isEqualTo(ReportTargetType.USER);
            assertThat(ModerationAction.isValid(action)).as(action).isTrue();
            assertThat(ModerationAction.isValidFilter(action)).as(action).isTrue();
            assertThat(ModerationAction.resolveFilter(action)).as(action).containsExactly(action);
            assertThat(ModerationAction.resolveFilter("USER")).as(action).contains(action);
        }
    }

    @Test
    void autoActionsAreDistinctFromManualOnes() {
        assertThat(ModerationAction.USER_AUTO_UNBAN).isNotEqualTo(ModerationAction.USER_UNBAN);
        assertThat(ModerationAction.USER_AUTO_UNMUTE).isNotEqualTo(ModerationAction.USER_UNMUTE);
        // 后台按精确动作名筛选时必须只命中自动解除，不能连带手动解除
        assertThat(ModerationAction.resolveFilter(ModerationAction.USER_AUTO_UNBAN))
                .doesNotContain(ModerationAction.USER_UNBAN);
    }

    @Test
    void autoActionNamesFitTheColumnWidth() {
        // t_moderation_log.action 为 VARCHAR(32)
        for (String action : List.of(ModerationAction.USER_AUTO_UNBAN, ModerationAction.USER_AUTO_UNMUTE)) {
            assertThat(action.length()).as(action).isLessThanOrEqualTo(32);
        }
    }

    @Test
    void systemOperatorIsZeroAndRecognised() {
        assertThat(SystemOperator.ID).isZero();
        assertThat(SystemOperator.isSystem(0L)).isTrue();
        assertThat(SystemOperator.isSystem(1L)).isFalse();
        assertThat(SystemOperator.isSystem(null)).isFalse();
        assertThat(SystemOperator.DISPLAY_NAME).isNotBlank();
    }

    @Test
    void logExportActionBelongsToLogCategory() {
        assertThat(ModerationAction.LOG_ACTIONS).containsExactly(ModerationAction.ADMIN_LOG_EXPORT);
        assertThat(ModerationAction.isValid(ModerationAction.ADMIN_LOG_EXPORT)).isTrue();
        assertThat(ModerationAction.isValidFilter(ModerationAction.ADMIN_LOG_EXPORT)).isTrue();
        assertThat(ModerationAction.isValidFilter("LOG")).isTrue();
        assertThat(ModerationAction.resolveFilter("LOG"))
                .containsExactly(ModerationAction.ADMIN_LOG_EXPORT);
        // 精确动作名筛选不连带其它类别
        assertThat(ModerationAction.resolveFilter(ModerationAction.ADMIN_LOG_EXPORT))
                .containsExactly(ModerationAction.ADMIN_LOG_EXPORT);
        // 前缀推断对 ADMIN_LOG_EXPORT 会误得 ADMIN；实际落库显式写 target_type=LOG（target_id=0），展示推断必须对齐
        assertThat(ModerationAction.targetTypeOf(ModerationAction.ADMIN_LOG_EXPORT))
                .isEqualTo(ModerationTargetType.LOG);
    }

    @Test
    void roleDisableAndReputationActionsBelongToUserCategory() {
        for (String action : List.of(ModerationAction.USER_ROLE_CHANGE, ModerationAction.USER_DISABLE,
                ModerationAction.USER_ENABLE, ModerationAction.USER_REPUTATION_ADJUST)) {
            assertThat(ModerationAction.USER_ACTIONS).as(action).contains(action);
            assertThat(ModerationAction.isValid(action)).as(action).isTrue();
            assertThat(ModerationAction.isValidFilter(action)).as(action).isTrue();
            assertThat(ModerationAction.resolveFilter(action)).as(action).containsExactly(action);
            assertThat(ModerationAction.resolveFilter("USER")).as(action).contains(action);
            assertThat(action.length()).as(action).isLessThanOrEqualTo(32);
        }
    }

    @Test
    void badgeActionsFormTheirOwnCategory() {
        assertThat(ModerationAction.BADGE_ACTIONS).containsExactly(
                ModerationAction.BADGE_CREATE, ModerationAction.BADGE_UPDATE, ModerationAction.BADGE_DELETE,
                ModerationAction.BADGE_GRANT, ModerationAction.BADGE_REVOKE);
        // CRUD 以徽章定义为目标；手颁 / 回收以用户为目标（落库时显式写 target_type，前缀推断仅辅助展示）
        assertThat(ModerationAction.targetTypeOf(ModerationAction.BADGE_CREATE))
                .isEqualTo(ModerationTargetType.BADGE);
        assertThat(ModerationAction.targetTypeOf(ModerationAction.BADGE_GRANT))
                .isEqualTo(ModerationTargetType.USER);
        for (String action : ModerationAction.BADGE_ACTIONS) {
            assertThat(ModerationAction.isValid(action)).as(action).isTrue();
            assertThat(ModerationAction.isValidFilter(action)).as(action).isTrue();
            assertThat(ModerationAction.resolveFilter(action)).as(action).containsExactly(action);
            assertThat(action.length()).as(action).isLessThanOrEqualTo(32);
        }
        assertThat(ModerationAction.isValidFilter("BADGE")).isTrue();
        assertThat(ModerationAction.resolveFilter("BADGE")).containsExactlyInAnyOrder(
                ModerationAction.BADGE_CREATE, ModerationAction.BADGE_UPDATE, ModerationAction.BADGE_DELETE,
                ModerationAction.BADGE_GRANT, ModerationAction.BADGE_REVOKE);
    }

    @Test
    void reportAutoConvergeJoinsTheReportCategory() {
        // 按类别筛举报日志时若漏掉自动收敛动作，联动收敛的历史会在后台凭空消失（文档点名的联动点）
        assertThat(ModerationAction.isValid(ModerationAction.REPORT_AUTO_CONVERGE)).isTrue();
        assertThat(ModerationAction.isValidFilter(ModerationAction.REPORT_AUTO_CONVERGE)).isTrue();
        assertThat(ModerationAction.isValidFilter("REPORT")).isTrue();
        assertThat(ModerationAction.resolveFilter("REPORT")).containsExactly(
                ModerationAction.REPORT_RESOLVE, ModerationAction.REPORT_AUTO_CONVERGE);
        assertThat(ModerationAction.resolveFilter(ModerationAction.REPORT_AUTO_CONVERGE))
                .containsExactly(ModerationAction.REPORT_AUTO_CONVERGE);
        // 精确动作名筛选不得连带主工单动作
        assertThat(ModerationAction.resolveFilter(ModerationAction.REPORT_AUTO_CONVERGE))
                .doesNotContain(ModerationAction.REPORT_RESOLVE);
        assertThat(ModerationAction.REPORT_AUTO_CONVERGE.length()).isLessThanOrEqualTo(32);
        // 前缀推断归 REPORT 类（审计行落库时以内容目标类型显式写入，前缀推断仅辅助展示）
        assertThat(ModerationAction.targetTypeOf(ModerationAction.REPORT_AUTO_CONVERGE))
                .isEqualTo("REPORT");
    }

    @Test
    void announcementScheduleActionsJoinTheAnnouncementCategory() {
        // 公告定时发布轮次：排期 / 撤销 / 到点自动发布必须进入公告类别，
        // 否则按「公告类」筛治理日志时定时发布的审计痕迹会凭空消失
        for (String action : List.of(ModerationAction.ANNOUNCEMENT_SCHEDULE,
                ModerationAction.ANNOUNCEMENT_SCHEDULE_CANCEL, ModerationAction.ANNOUNCEMENT_AUTO_PUBLISH)) {
            assertThat(ModerationAction.ANNOUNCEMENT_ACTIONS).as(action).contains(action);
            assertThat(ModerationAction.isValid(action)).as(action).isTrue();
            assertThat(ModerationAction.isValidFilter(action)).as(action).isTrue();
            assertThat(ModerationAction.resolveFilter(action)).as(action).containsExactly(action);
            assertThat(ModerationAction.resolveFilter("ANNOUNCEMENT")).as(action).contains(action);
            assertThat(ModerationAction.targetTypeOf(action)).as(action).isEqualTo("ANNOUNCEMENT");
            assertThat(action.length()).as(action).isLessThanOrEqualTo(32);
        }
    }

    @Test
    void tagGovernanceActionsJoinTheTaxonomyCategory() {
        // 标签治理轮次：新建 / 启停 / 别名增删必须进入分类学类别，
        // 否则按「分类学」筛治理日志时这些审计痕迹会凭空消失
        List<String> tagGovernance = List.of(ModerationAction.TAG_CREATE, ModerationAction.TAG_ACTIVATE,
                ModerationAction.TAG_DEACTIVATE, ModerationAction.TAG_ALIAS_ADD,
                ModerationAction.TAG_ALIAS_REMOVE);
        assertThat(ModerationAction.TAXONOMY_ACTIONS).containsAll(tagGovernance);
        for (String action : tagGovernance) {
            assertThat(ModerationAction.isValid(action)).as(action).isTrue();
            assertThat(ModerationAction.isValidFilter(action)).as(action).isTrue();
            assertThat(ModerationAction.resolveFilter(action)).as(action).containsExactly(action);
            assertThat(ModerationAction.resolveFilter("TAXONOMY")).as(action).contains(action);
            // 前缀推断即可得 TAG，不需要 targetTypeOf 的例外分支
            assertThat(ModerationAction.targetTypeOf(action)).as(action).isEqualTo(ModerationTargetType.TAG);
            assertThat(action.length()).as(action).isLessThanOrEqualTo(32);
        }
        // 精确动作名筛选不得连带同类其它动作
        assertThat(ModerationAction.resolveFilter(ModerationAction.TAG_CREATE))
                .doesNotContain(ModerationAction.TAG_RENAME, ModerationAction.TAG_MERGE);
    }

    @Test
    void sensitiveWordActionsFormTheirOwnCategory() {
        // 动态敏感词词库轮次：7 个动作必须进入独立类别，否则按「敏感词词库」筛治理日志时查不到任何记录
        List<String> actions = List.of(ModerationAction.SENSITIVE_WORD_CREATE,
                ModerationAction.SENSITIVE_WORD_UPDATE, ModerationAction.SENSITIVE_WORD_ACTIVATE,
                ModerationAction.SENSITIVE_WORD_DEACTIVATE, ModerationAction.SENSITIVE_WORD_DELETE,
                ModerationAction.SENSITIVE_WORD_BATCH_IMPORT, ModerationAction.SENSITIVE_WORD_RELOAD);
        assertThat(ModerationAction.SENSITIVE_WORD_ACTIONS).containsExactlyElementsOf(actions);

        for (String action : actions) {
            assertThat(action.length()).as(action).isLessThanOrEqualTo(32);
            assertThat(ModerationAction.isValid(action)).as(action).isTrue();
            assertThat(ModerationAction.isValidFilter(action)).as(action).isTrue();
            assertThat(ModerationAction.resolveFilter(action)).as(action).containsExactly(action);
            assertThat(ModerationAction.resolveFilter("SENSITIVE_WORD")).as(action).contains(action);
            assertThat(ModerationAction.targetTypeOf(action)).as(action)
                    .isEqualTo(ModerationTargetType.SENSITIVE_WORD);
        }

        assertThat(ModerationAction.isValidFilter("SENSITIVE_WORD")).isTrue();
        // 精确动作名不连带同类其它动作
        assertThat(ModerationAction.resolveFilter(ModerationAction.SENSITIVE_WORD_CREATE))
                .doesNotContain(ModerationAction.SENSITIVE_WORD_UPDATE, ModerationAction.SENSITIVE_WORD_DELETE);
        // 类别之间不串扰
        assertThat(ModerationAction.resolveFilter("SENSITIVE_WORD"))
                .doesNotContain(ModerationAction.TAG_CREATE, ModerationAction.BADGE_CREATE);
    }

    @Test
    void nullActionIsRejectedWithoutThrowingNpe() {
        // targetTypeOf(null) 原实现在 action.indexOf('_') 处抛 NPE；
        // isValid(null) 原实现在 List.of(...).contains(null) 处抛 NPE（不可变集合拒绝 null）
        assertThat(ModerationAction.targetTypeOf(null)).isNull();
        assertThat(ModerationAction.isValid(null)).isFalse();
        // 空筛选值是合法输入（= 不过滤），与 isValid 的语义不同
        assertThat(ModerationAction.isValidFilter(null)).isTrue();
    }

    @Test
    void naiveFirstUnderscorePrefixWouldBreakSensitiveWordTargetType() {
        // 这条用例记录的是「为什么 targetTypeOf 必须有 SENSITIVE_WORD_ 特判」：
        // 目标类型自带下划线，按首个下划线切会得到 SENSITIVE —— 9 字符，塞得进 VARCHAR(16)，
        // 落库不会报错；但它不在 ModerationTargetType.ALL 里，后台按 targetType 筛选会直接 400。
        String naive = ModerationAction.SENSITIVE_WORD_CREATE.substring(
                0, ModerationAction.SENSITIVE_WORD_CREATE.indexOf('_'));
        assertThat(naive).isEqualTo("SENSITIVE");
        assertThat(naive.length()).isLessThanOrEqualTo(16);
        assertThat(ModerationTargetType.isValid(naive)).isFalse();

        // 真正的推断必须落在合法值上
        assertThat(ModerationAction.targetTypeOf(ModerationAction.SENSITIVE_WORD_CREATE))
                .isNotEqualTo(naive)
                .isEqualTo(ModerationTargetType.SENSITIVE_WORD);
        assertThat(ModerationTargetType.isValid(
                ModerationAction.targetTypeOf(ModerationAction.SENSITIVE_WORD_CREATE))).isTrue();
    }

    @Test
    void appealActionsFormTheirOwnCategoryTargetingAppealItself() {
        // 用户申诉系统轮次：审理通过/驳回必须进入独立类别，且 target_type 落 APPEAL（申诉单自身），
        // 而不是前缀推断会误得的 "APPEAL"——这里前缀恰好正确，但仍需显式回归防止后续改名漂移
        List<String> actions = List.of(ModerationAction.APPEAL_APPROVE, ModerationAction.APPEAL_REJECT);
        assertThat(ModerationAction.APPEAL_ACTIONS).containsExactlyElementsOf(actions);

        for (String action : actions) {
            assertThat(action.length()).as(action).isLessThanOrEqualTo(32);
            assertThat(ModerationAction.isValid(action)).as(action).isTrue();
            assertThat(ModerationAction.isValidFilter(action)).as(action).isTrue();
            assertThat(ModerationAction.resolveFilter(action)).as(action).containsExactly(action);
            assertThat(ModerationAction.resolveFilter("APPEAL")).as(action).contains(action);
            assertThat(ModerationAction.targetTypeOf(action)).as(action)
                    .isEqualTo(ModerationTargetType.APPEAL);
        }

        assertThat(ModerationAction.isValidFilter("APPEAL")).isTrue();
        // 精确动作名不连带同类其它动作（通过/驳回互不包含）
        assertThat(ModerationAction.resolveFilter(ModerationAction.APPEAL_APPROVE))
                .doesNotContain(ModerationAction.APPEAL_REJECT);
    }
}
