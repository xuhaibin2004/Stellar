package com.stellarloft.identity.api;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link ReputationAction#ADMIN_ADJUST}（管理员人工调分）的契约约束：
 * 名义值为 0（实际 delta 由调用方显式传入，不走 {@code nominalDelta()} 通道），
 * 公开明细文案固定为「管理员调整声望」且<b>不含操作人信息</b>。
 */
class ReputationActionTest {

    @Test
    void adminAdjustHasZeroNominalDeltaAndUserFacingLabel() {
        assertThat(ReputationAction.ADMIN_ADJUST.nominalDelta()).isZero();
        assertThat(ReputationAction.ADMIN_ADJUST.label()).isEqualTo("管理员调整声望");
        assertThat(ReputationAction.ADMIN_ADJUST.defaultTargetType()).isEqualTo("USER");
    }

    @Test
    void labelOfResolvesAdminAdjustAndKeepsUnknownActionFallback() {
        assertThat(ReputationAction.labelOf("ADMIN_ADJUST")).isEqualTo("管理员调整声望");
        // 历史遗留动作名（枚举删除后仍可能存在于 t_reputation_log）原样回显，不抛错
        assertThat(ReputationAction.labelOf("LEGACY_ACTION")).isEqualTo("LEGACY_ACTION");
    }
}
