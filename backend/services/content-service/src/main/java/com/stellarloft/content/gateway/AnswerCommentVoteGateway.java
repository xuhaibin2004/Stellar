package com.stellarloft.content.gateway;

import com.stellarloft.content.domain.vo.VoteDirection;
import com.stellarloft.content.domain.vo.VoteTally;

import java.util.Optional;

/**
 * 回答评论投票端口。
 *
 * <p>与 {@link AnswerVoteGateway} 形状相同、聚合不同（{@code t_answer_comment_vote}
 * vs {@code t_answer_vote}），因此不共用父接口——聚合边界不该为了让两个端口
 * 长得一样而合并。
 *
 * <p>同样必须是两个原语：{@code deleteUpvote} 的 SQL 带 {@code AND value = 1}，
 * 「取消赞同」不能连带删除反对票（见 {@link AnswerVoteGateway} 的说明）。
 *
 * <p><b>与回答投票的唯一实质差异：调用方使用 {@code READ_COMMITTED} 事务。</b>
 * 本接口不声明隔离级别——隔离级别属于用例（Exe）的事务边界，写进实现类会被
 * 调用方的事务覆盖或反之，两个投票实现互相污染。
 */
public interface AnswerCommentVoteGateway {

    /**
     * 投票（赞同 / 反对）：先尝试切换反向票，再幂等插入。
     *
     * @return 迁移前的方向；{@link Optional#empty()} 表示无变化（重复同向票）
     */
    Optional<VoteDirection> cast(Long commentId, Long userId, VoteDirection target);

    /**
     * 撤票：只删除 {@code direction} 方向的票，反向票原样保留。
     *
     * @return 被撤销的方向；{@link Optional#empty()} 表示本来就没有该方向的票
     */
    Optional<VoteDirection> retract(Long commentId, Long userId, VoteDirection direction);

    /** 当前票向。仅幂等 no-op 分支需要回读 */
    VoteDirection directionOf(Long commentId, Long userId);

    /** 同事务内重读的计数，不做 Java 侧累加 */
    VoteTally tally(Long commentId);
}
