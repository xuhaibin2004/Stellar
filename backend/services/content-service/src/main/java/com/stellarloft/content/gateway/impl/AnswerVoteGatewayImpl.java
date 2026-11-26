package com.stellarloft.content.gateway.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.stellarloft.content.gateway.AnswerVoteGateway;
import com.stellarloft.content.entity.Answer;
import com.stellarloft.content.entity.AnswerVote;
import com.stellarloft.content.domain.vo.VoteDirection;
import com.stellarloft.content.domain.vo.VoteTally;
import com.stellarloft.content.map.AnswerMapper;
import com.stellarloft.content.map.AnswerVoteMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/**
 * {@link AnswerVoteGateway} 的 MyBatis-Plus 实现。
 *
 * <p>六条条件 SQL 的<b>分支顺序与计数算术</b>全部封在这里。这些算术（{@code +1/-1}、
 * {@code +1/0}、{@code -1/+1}、{@code 0/+1}）原本散在 App 层的 applyUpvote / applyDownvote
 * 里，靠 6 处精确断言守护；上移后必须由 {@code AnswerVoteGatewayImplTest} 逐条钉住，
 * 否则是静默的覆盖率下降——全模块没有任何 {@code @SpringBootTest}，SQL 语义从未被真实验证。
 *
 * <p>本类同时持有 {@code AnswerMapper}：投票计数物理上存在 {@code t_answer} 行上
 * （反范式快照），{@link #tally} 读的是投票聚合自己的投影，不是回答聚合的完整视图。
 * 待 P6 落地 {@code AnswerGateway} 后，此处可改为委托该端口，避免两个 Impl 共享同一 Mapper。
 */
@Repository
@RequiredArgsConstructor
public class AnswerVoteGatewayImpl implements AnswerVoteGateway {

    private final AnswerVoteMapper answerVoteMapper;
    private final AnswerMapper answerMapper;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<VoteDirection> cast(Long answerId, Long userId, VoteDirection target) {
        if (target != VoteDirection.UP && target != VoteDirection.DOWN) {
            // 传入 NONE 会掉进下面的反对分支并真的写一张反对票——宁可炸掉也不要静默投错票
            throw new IllegalArgumentException("cast 的目标方向只能是 UP 或 DOWN，收到：" + target);
        }
        if (target == VoteDirection.UP) {
            // 先尝试切换：反对 → 赞同，计数 +1/-1
            if (answerVoteMapper.switchToUpvote(answerId, userId) > 0) {
                answerMapper.adjustVoteCount(answerId, 1, -1);
                return Optional.of(VoteDirection.DOWN);
            }
            // 再尝试插入：无票 → 赞同，计数 +1/0
            if (answerVoteMapper.insertUpvoteIfAbsent(IdWorker.getId(), answerId, userId) > 0) {
                answerMapper.adjustVoteCount(answerId, 1, 0);
                return Optional.of(VoteDirection.NONE);
            }
            // 已是赞同票：幂等 no-op
            return Optional.empty();
        }
        if (answerVoteMapper.switchToDownvote(answerId, userId) > 0) {
            answerMapper.adjustVoteCount(answerId, -1, 1);
            return Optional.of(VoteDirection.UP);
        }
        if (answerVoteMapper.insertDownvoteIfAbsent(IdWorker.getId(), answerId, userId) > 0) {
            answerMapper.adjustVoteCount(answerId, 0, 1);
            return Optional.of(VoteDirection.NONE);
        }
        return Optional.empty();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<VoteDirection> retract(Long answerId, Long userId, VoteDirection direction) {
        if (direction != VoteDirection.UP && direction != VoteDirection.DOWN) {
            // 传入 NONE 会走反对分支，把反对票删掉——这正是「取消赞同误删反对票」的入口
            throw new IllegalArgumentException("retract 的方向只能是 UP 或 DOWN，收到：" + direction);
        }
        // 只删对应方向的票：取消赞同不能连带删掉反对票（见 deleteUpvote 的 SQL 条件）
        boolean removed = direction == VoteDirection.UP
                ? answerVoteMapper.deleteUpvote(answerId, userId) > 0
                : answerVoteMapper.deleteDownvote(answerId, userId) > 0;
        if (!removed) {
            return Optional.empty();
        }
        answerMapper.adjustVoteCount(answerId,
                direction == VoteDirection.UP ? -1 : 0,
                direction == VoteDirection.DOWN ? -1 : 0);
        return Optional.of(direction);
    }

    @Override
    public VoteDirection directionOf(Long answerId, Long userId) {
        AnswerVote row = answerVoteMapper.selectOne(new LambdaQueryWrapper<AnswerVote>()
                .eq(AnswerVote::getAnswerId, answerId)
                .eq(AnswerVote::getUserId, userId));
        if (row == null || row.getValue() == null || row.getValue() == 0) {
            return VoteDirection.NONE;
        }
        return row.getValue() == 1 ? VoteDirection.UP : VoteDirection.DOWN;
    }

    @Override
    public VoteTally tally(Long answerId) {
        Answer row = answerMapper.selectById(answerId);
        if (row == null) {
            // 行消失（被硬删）：计数归零，不让响应 NPE
            return VoteTally.ZERO;
        }
        return new VoteTally(
                row.getUpvoteCount() == null ? 0 : row.getUpvoteCount(),
                row.getDownvoteCount() == null ? 0 : row.getDownvoteCount());
    }
}
