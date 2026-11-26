package com.stellarloft.content.gateway.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.stellarloft.content.gateway.AnswerCommentVoteGateway;
import com.stellarloft.content.entity.AnswerComment;
import com.stellarloft.content.entity.AnswerCommentVote;
import com.stellarloft.content.domain.vo.VoteDirection;
import com.stellarloft.content.domain.vo.VoteTally;
import com.stellarloft.content.map.AnswerCommentMapper;
import com.stellarloft.content.map.AnswerCommentVoteMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/**
 * {@link AnswerCommentVoteGateway} 的 MyBatis-Plus 实现。
 *
 * <p>六条条件 SQL 的分支顺序与计数算术全部封在这里，由
 * {@code AnswerCommentVoteGatewayImplTest} 逐条钉住——原
 * {@code AnswerCommentVoteServiceImplTest} 的 12 项三态矩阵断言依赖这些算术，
 * 上移后必须在新位置重建，否则是静默的覆盖率下降。
 *
 * <p><b>为什么这里不写 {@code isolation = READ_COMMITTED}：</b>
 * 评论投票与回答投票都需要 RC 来消除「反向切换 UPDATE 未命中间隙锁 + INSERT IGNORE
 * 插入意向锁」的并发死锁；隔离级别统一写在各自的事务编排层，GatewayImpl 只声明
 * {@code MANDATORY}，把「必须在调用方事务内」这条约束固化下来。
 */
@Repository
@RequiredArgsConstructor
public class AnswerCommentVoteGatewayImpl implements AnswerCommentVoteGateway {

    private final AnswerCommentVoteMapper answerCommentVoteMapper;
    private final AnswerCommentMapper answerCommentMapper;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<VoteDirection> cast(Long commentId, Long userId, VoteDirection target) {
        if (target != VoteDirection.UP && target != VoteDirection.DOWN) {
            // 传入 NONE 会掉进下面的反对分支并真的写一张反对票
            throw new IllegalArgumentException("cast 的目标方向只能是 UP 或 DOWN，收到：" + target);
        }
        if (target == VoteDirection.UP) {
            // 反对 → 赞同：计数 +1/-1
            if (answerCommentVoteMapper.switchToUpvote(commentId, userId) > 0) {
                answerCommentMapper.adjustVoteCount(commentId, 1, -1);
                return Optional.of(VoteDirection.DOWN);
            }
            // 无票 → 赞同：计数 +1/0
            if (answerCommentVoteMapper.insertUpvoteIfAbsent(IdWorker.getId(), commentId, userId) > 0) {
                answerCommentMapper.adjustVoteCount(commentId, 1, 0);
                return Optional.of(VoteDirection.NONE);
            }
            return Optional.empty();
        }
        if (answerCommentVoteMapper.switchToDownvote(commentId, userId) > 0) {
            answerCommentMapper.adjustVoteCount(commentId, -1, 1);
            return Optional.of(VoteDirection.UP);
        }
        if (answerCommentVoteMapper.insertDownvoteIfAbsent(IdWorker.getId(), commentId, userId) > 0) {
            answerCommentMapper.adjustVoteCount(commentId, 0, 1);
            return Optional.of(VoteDirection.NONE);
        }
        return Optional.empty();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<VoteDirection> retract(Long commentId, Long userId, VoteDirection direction) {
        if (direction != VoteDirection.UP && direction != VoteDirection.DOWN) {
            // 传入 NONE 会走反对分支，把反对票删掉——「取消赞同误删反对票」的入口
            throw new IllegalArgumentException("retract 的方向只能是 UP 或 DOWN，收到：" + direction);
        }
        boolean removed = direction == VoteDirection.UP
                ? answerCommentVoteMapper.deleteUpvote(commentId, userId) > 0
                : answerCommentVoteMapper.deleteDownvote(commentId, userId) > 0;
        if (!removed) {
            return Optional.empty();
        }
        answerCommentMapper.adjustVoteCount(commentId,
                direction == VoteDirection.UP ? -1 : 0,
                direction == VoteDirection.DOWN ? -1 : 0);
        return Optional.of(direction);
    }

    @Override
    public VoteDirection directionOf(Long commentId, Long userId) {
        AnswerCommentVote row = answerCommentVoteMapper.selectOne(
                new LambdaQueryWrapper<AnswerCommentVote>()
                        .eq(AnswerCommentVote::getAnswerCommentId, commentId)
                        .eq(AnswerCommentVote::getUserId, userId));
        if (row == null || row.getValue() == null || row.getValue() == 0) {
            return VoteDirection.NONE;
        }
        return row.getValue() == 1 ? VoteDirection.UP : VoteDirection.DOWN;
    }

    @Override
    public VoteTally tally(Long commentId) {
        AnswerComment row = answerCommentMapper.selectById(commentId);
        if (row == null) {
            // 行消失（并发硬删）：计数归零，不让响应 NPE
            return VoteTally.ZERO;
        }
        return new VoteTally(
                row.getUpvoteCount() == null ? 0 : row.getUpvoteCount(),
                row.getDownvoteCount() == null ? 0 : row.getDownvoteCount());
    }
}
