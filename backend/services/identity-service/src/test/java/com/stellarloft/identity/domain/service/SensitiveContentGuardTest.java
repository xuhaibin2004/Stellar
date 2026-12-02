package com.stellarloft.identity.domain.service;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.sensitive.MatchMode;
import com.stellarloft.common.sensitive.SensitiveWordMatcher;
import com.stellarloft.common.sensitive.SensitiveWordRule;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 身份域门卫的契约：文案与业务码必须与 {@code content} / {@code notification} 的同名类逐字一致。
 *
 * <p>「三个入口一句话」不是审美问题：若注册被拒说「用户名含敏感词」而发帖被拒说「内容含敏感词」，
 * 攻击者就能通过对比不同入口的响应文案判断哪条路径查了词库。
 */
class SensitiveContentGuardTest {

    @Test
    void hitThrowsValidationFailedWithTheSharedMessage() {
        SensitiveContentGuard guard = guardWith(new SensitiveWordMatcher(""),
                new SensitiveWordRule("违禁词", MatchMode.CONTAINS));

        assertThatThrownBy(() -> guard.assertClean("昵称里有违禁词"))
                .isInstanceOf(BizException.class)
                .hasMessage("内容包含敏感词，请修改后重试")
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));
        assertThat(SensitiveContentGuard.REJECT_MESSAGE).isEqualTo("内容包含敏感词，请修改后重试");
    }

    @Test
    void cleanTextPassesAndAnySingleHitRejects() {
        SensitiveContentGuard guard = guardWith(new SensitiveWordMatcher(""),
                new SensitiveWordRule("违禁词", MatchMode.CONTAINS));

        assertThatCode(() -> guard.assertClean("星野", "Java / 后端", "Spring")).doesNotThrowAnyException();
        // 多字段里只有最后一个命中，也必须整单拒绝
        assertThatThrownBy(() -> guard.assertClean("星野", "Java / 后端", "违禁词")).isInstanceOf(BizException.class);
        // null / 空串是合法输入（简介可选），内核直接跳过
        assertThatCode(() -> guard.assertClean("星野", null, "")).doesNotThrowAnyException();
    }

    @Test
    void containsAnswersWithoutThrowing() {
        SensitiveContentGuard guard = guardWith(new SensitiveWordMatcher(""),
                new SensitiveWordRule("违禁词", MatchMode.CONTAINS));

        assertThat(guard.contains("这里有违禁词")).isTrue();
        assertThat(guard.contains("这里是干净的")).isFalse();
        assertThat(guard.contains((String[]) null)).isFalse();
    }

    @Test
    void disablingTheSwitchTurnsTheWholeGuardIntoANoOp() {
        SensitiveWordMatcher matcher = new SensitiveWordMatcher("");
        matcher.updateDynamicRules(List.of(new SensitiveWordRule("违禁词", MatchMode.CONTAINS)), 1L);
        SensitiveContentGuard disabled = new SensitiveContentGuard(matcher, false);

        assertThat(disabled.isEnabled()).isFalse();
        // 关闭是「整体退出拦截」，两个入口必须同时失效——否则会出现「assertClean 放行但 contains 仍拦」的裂缝
        assertThatCode(() -> disabled.assertClean("这里有违禁词")).doesNotThrowAnyException();
        assertThat(disabled.contains("这里有违禁词")).isFalse();
    }

    @Test
    void enabledSwitchKeepsTheGuardLive() {
        SensitiveWordMatcher matcher = new SensitiveWordMatcher("");
        matcher.updateDynamicRules(List.of(new SensitiveWordRule("违禁词", MatchMode.CONTAINS)), 1L);
        SensitiveContentGuard enabled = new SensitiveContentGuard(matcher, true);

        assertThat(enabled.isEnabled()).isTrue();
        assertThat(enabled.contains("这里有违禁词")).isTrue();
    }

    private static SensitiveContentGuard guardWith(SensitiveWordMatcher matcher, SensitiveWordRule rule) {
        matcher.updateDynamicRules(List.of(rule), 1L);
        return new SensitiveContentGuard(matcher, true);
    }
}
