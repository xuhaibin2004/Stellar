package com.stellarloft.notification.api;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link AppealTypeRef} 的契约约束：notification-service 靠它判断「这条申诉是不是封禁申诉」
 * 来决定邮件通道（I2 事务性 vs I3 通知邮件），取值必须与 governance 侧
 * {@code AppealType} 逐字一致，且 {@code isBanAppeal} 只能对 USER_BAN 返回 true——
 * 判断错了会导致封禁用户收不到任何申诉结果通知（见 USER_BAN 安全邮件链路排查）。
 */
class AppealTypeRefTest {

    @Test
    void allFiveTypesAreValid() {
        for (String type : AppealTypeRef.ALL) {
            assertThat(AppealTypeRef.isValid(type)).as(type).isTrue();
        }
        assertThat(AppealTypeRef.ALL).containsExactly(AppealTypeRef.USER_BAN, AppealTypeRef.USER_MUTE,
                AppealTypeRef.CONTENT_HIDE, AppealTypeRef.CONTENT_REJECT, AppealTypeRef.CONTENT_DELETE);
    }

    @Test
    void isValidRejectsNullAndForeignValues() {
        assertThat(AppealTypeRef.isValid(null)).isFalse();
        assertThat(AppealTypeRef.isValid("")).isFalse();
        assertThat(AppealTypeRef.isValid("user_ban")).isFalse();
        assertThat(AppealTypeRef.isValid("NOT_A_TYPE")).isFalse();
    }

    @Test
    void onlyUserBanIsABanAppeal() {
        // 核心红线：只有 USER_BAN 走 I2 事务性账号邮件（绕过偏好，封禁用户才能收到），
        // 其余四类走 I3 通知邮件——判断错了会导致双发或漏发
        assertThat(AppealTypeRef.isBanAppeal(AppealTypeRef.USER_BAN)).isTrue();
        for (String nonBan : java.util.List.of(AppealTypeRef.USER_MUTE, AppealTypeRef.CONTENT_HIDE,
                AppealTypeRef.CONTENT_REJECT, AppealTypeRef.CONTENT_DELETE)) {
            assertThat(AppealTypeRef.isBanAppeal(nonBan)).as(nonBan).isFalse();
        }
        assertThat(AppealTypeRef.isBanAppeal(null)).isFalse();
        assertThat(AppealTypeRef.isBanAppeal("NOT_A_TYPE")).isFalse();
    }

    @Test
    void labelOfCoversEveryTypeAndFallsBackForUnknown() {
        assertThat(AppealTypeRef.labelOf(AppealTypeRef.USER_BAN)).isEqualTo("账号封禁");
        assertThat(AppealTypeRef.labelOf(AppealTypeRef.USER_MUTE)).isEqualTo("账号禁言");
        assertThat(AppealTypeRef.labelOf(AppealTypeRef.CONTENT_HIDE)).isEqualTo("内容隐藏");
        assertThat(AppealTypeRef.labelOf(AppealTypeRef.CONTENT_REJECT)).isEqualTo("内容驳回");
        assertThat(AppealTypeRef.labelOf(AppealTypeRef.CONTENT_DELETE)).isEqualTo("内容删除");
        assertThat(AppealTypeRef.labelOf(null)).isEqualTo("未知");
        assertThat(AppealTypeRef.labelOf("NOT_A_TYPE")).isEqualTo("未知");
    }
}
