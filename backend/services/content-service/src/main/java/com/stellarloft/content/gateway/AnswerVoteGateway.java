package com.stellarloft.content.gateway;

import com.stellarloft.content.domain.vo.VoteDirection;
import com.stellarloft.content.domain.vo.VoteTally;

import java.util.Optional;

/**
 * 回答投票端口。
 *
 * <p><b>必须是两个原语，不能是一个 {@code moveTo(target)}。</b>
 * 现有实现里「取消赞同」只执行 {@code DELETE ... AND value = 1}，当前是反对票时不动它
 * （见 {@code AnswerVoteMapper#deleteUpvote}）。若抽象成 {@code moveTo(NONE)}，
 * 实现者会自然地「删掉任意方向的票」——取消赞同会连带删除反对票，是真实的业务回归。
 * {@link #cast} 与 {@link #retract} 的分离把这个区别写进了类型签名。
 *
 * <p>两个写方法都带 {@code Propagation.MANDATORY}：计数的原子调整必须与
 * 声望记账、事件发布处于同一事务，否则部分提交会留下「票变了但计数没变」的脏状态。
 */
public interface AnswerVoteGateway {

    /**
     * 投票（赞同 / 反对）：先尝试切换反向票，再幂等插入。
     *
     * <p>计数调整由实现内部完成，调用方不得再动 {@code adjustVoteCount}。
     *
     * @return 迁移前的方向；{@link Optional#empty()} 表示无变化（重复同向票），
     *         调用方不得记账、不得发事件
     */
    Optional<VoteDirection> cast(Long answerId, Long userId, VoteDirection target);

    /**
     * 撤票：只删除 {@code direction} 方向的票，反向票原样保留。
     *
     * @return 被撤销的方向；{@link Optional#empty()} 表示本来就没有该方向的票
     */
    Optional<VoteDirection> retract(Long answerId, Long userId, VoteDirection direction);

    /** 当前票向。仅幂等 no-op 分支需要回读，让响应如实反映行状态 */
    VoteDirection directionOf(Long answerId, Long userId);

    /**
     * 同事务内重读的计数。
     *
     * <p>不要拿 delta 在 Java 侧累加：数据库侧有 {@code GREATEST(..., 0)} 钳制，
     * Java 侧从旧值推算会在并发下漂移。
     */
    VoteTally tally(Long answerId);
}
