package com.stellarloft.identity.api;

/**
 * 管理员人工调分结果（Phase「身份与激励后台闭环」新增）。
 *
 * <p>{@code nominalDelta} 是管理员请求的名义值；{@code appliedDelta} 是按 0 下限截断后
 * 实际写入 {@code t_reputation_log} 的值——声望不足扣减时两者可能不同（如声望 10 调 -50
 * 只实扣 10），且截断后 {@code appliedDelta == 0} 时<b>不写流水行</b>（死守
 * {@code SUM(delta) == t_user.reputation} 不变量）。{@code currentLevel} 按调整后声望即时计算。
 */
public record AdminReputationAdjustResponse(
        Long userId,
        int previousReputation,
        int nominalDelta,
        int appliedDelta,
        int currentReputation,
        ReputationLevel currentLevel
) {
}
