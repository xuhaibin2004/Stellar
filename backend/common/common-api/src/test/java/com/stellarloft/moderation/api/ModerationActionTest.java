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
}
