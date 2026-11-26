package com.stellarloft.content.domain.service;

import com.stellarloft.content.domain.vo.VoteDirection;
import com.stellarloft.identity.api.ReputationAction;

import java.util.Optional;

/**
 * 投票的声望结算策略。
 *
 * <p>把「哪些票态迁移该记账」从流程代码里剥离出来：改造前 upvote / cancelUpvote /
 * downvote / cancelDownvote 四个方法各写一份声望调用，四处重复且口径靠注释同步。
 * 收敛成一条 (from, to) 判定后，四个动作共用同一张真值表。
 *
 * <p>口径（与改造前逐条一致）：赞同进账 +2、取消赞同 −2，<b>反对不进声望账本</b>。
 * 于是「反对」只在从赞同切过来时需要补一笔取消结算，其余情形无动作。
 *
 * <p>纯静态类，与 {@code QuotaPolicy} / {@code BoardPolicy} 同风格——无状态、无依赖注入，
 * 不注册为 Bean。
 */
public final class VoteReputationPolicy {

    private VoteReputationPolicy() {
    }

    /**
     * @param from 迁移前的方向，由 Gateway 返回，不会是 {@code null}
     * @param to   本次动作的目标方向；{@link VoteDirection#NONE} 表示撤票
     * @return 需要结算的声望动作；空表示不记账
     */
    public static Optional<ReputationAction> settlementOf(VoteDirection from, VoteDirection to) {
        if (from == to) {
            // 无迁移即无结算。调用方（Gateway.cast）本就不会在重复同向票时返回方向，
            // 这里再挡一次：否则「赞同 → 赞同」会被下面第一条判成 +2，重复计账
            return Optional.empty();
        }
        if (to == VoteDirection.UP) {
            // 任意 → 赞同：+2（含反对切赞同，此时旧方向的 -2 从未记账，所以只需 +2）
            return Optional.of(ReputationAction.ANSWER_UPVOTED);
        }
        if (from == VoteDirection.UP) {
            // 赞同 → 任意：−2（含切反对与撤票）
            return Optional.of(ReputationAction.ANSWER_UPVOTE_CANCELED);
        }
        // 反对 → 无票、无票 → 反对：反对方向不进账本
        return Optional.empty();
    }
}
