package com.stellarloft.content.service.answer.command;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.content.service.AnswerCommentService;
import com.stellarloft.content.service.QuestionService;
import com.stellarloft.content.vo.AnswerCommentRef;
import com.stellarloft.content.vo.AnswerCommentVoteResponse;
import com.stellarloft.content.vo.QuestionRef;
import com.stellarloft.content.event.AnswerCommentVotedEvent;
import com.stellarloft.content.gateway.AnswerCommentVoteGateway;
import com.stellarloft.content.domain.vo.VoteDirection;
import com.stellarloft.content.domain.vo.VoteTally;
import com.stellarloft.content.client.UserFacade;
import com.stellarloft.content.support.ContentBlockGuard;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.support.TransactionTemplate;
import com.stellarloft.content.support.DeadlockRetrySupport;

import java.util.Optional;

/**
 * 回答评论投票。与 {@link AnswerVoteCmdExe} 同构，两点刻意不同：
 * <ul>
 *   <li><b>不写声望账本</b>（取舍 259）：评论投票反复撤销的收益远大于风险，
 *       不给被评论者记 +2 也不扣分</li>
 *   <li><b>事件载荷带 answerId</b>：通知要能深链回「问题 → 回答 → 评论」三层</li>
 * </ul>
 *
 * <p><b>隔离级别是 {@link Isolation#READ_COMMITTED}，不是默认 RR。</b>
 * 这是第 21 轮实测结论：RR 下「反向切换 UPDATE 未命中间隙锁 + INSERT IGNORE 插入意向锁」
 * 会死锁；RC 同时让幂等 no-op 分支的重查能读到赢家已提交的票态与计数。
 *
 * <p>这条隔离级别只写在事务编排层，不下沉到 Gateway；回答投票同样在编排层使用 RC。
 * 两条投票链共享同一隔离语义，Gateway 只负责条件 SQL 与计数算术。
 *
 * <p>单入口 + 全私有辅助：{@code @Transactional} 一定作用在 CGLIB 代理入口上。
 * 改造前四个 public 方法各带事务，加一处方法间调用就会绕过代理、事务静默失效。
 */
@Slf4j
@Component
public class AnswerCommentVoteCmdExe {

    private final AnswerCommentVoteGateway answerCommentVoteGateway;
    /** 评论 / 回答 / 问题可见性入口；P5 落地 AnswerCommentGateway 后替换 */
    private final AnswerCommentService answerCommentService;
    private final QuestionService questionService;
    private final UserFacade userFacade;
    private final ApplicationEventPublisher eventPublisher;
    private final TransactionTemplate readCommittedTx;
    /** 拉黑扩域（P0）：投票前的双向拦截，fail-closed；撤票不拦 */
    private final ContentBlockGuard contentBlockGuard;

    public AnswerCommentVoteCmdExe(AnswerCommentVoteGateway answerCommentVoteGateway,
                                   AnswerCommentService answerCommentService,
                                   QuestionService questionService,
                                   UserFacade userFacade,
                                   ApplicationEventPublisher eventPublisher,
                                   PlatformTransactionManager transactionManager,
                                   ContentBlockGuard contentBlockGuard) {
        this.answerCommentVoteGateway = answerCommentVoteGateway;
        this.answerCommentService = answerCommentService;
        this.questionService = questionService;
        this.userFacade = userFacade;
        this.eventPublisher = eventPublisher;
        this.contentBlockGuard = contentBlockGuard;
        this.readCommittedTx = new TransactionTemplate(transactionManager);
        this.readCommittedTx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    /**
     * 执行一次评论投票动作。
     *
     * <p>幂等语义：重复同向票、撤销不存在的票都不报错，返回当前真实状态（200）。
     * 前置远端校验在事务外完成；投票写库显式维持 {@link Isolation#READ_COMMITTED}。
     *
     * @return 操作后的票向与重新读库的计数
     */
    public AnswerCommentVoteResponse execute(AnswerCommentVoteCmd cmd) {
        Long commentId = cmd.commentId();
        Long userId = cmd.userId();
        VoteAction action = cmd.action();

        Target target = validate(commentId, userId, action);

        return DeadlockRetrySupport.execute(readCommittedTx, status -> {
            Optional<VoteDirection> from = action.retract()
                    ? answerCommentVoteGateway.retract(commentId, userId, action.direction())
                    : answerCommentVoteGateway.cast(commentId, userId, action.direction());

            if (from.isEmpty()) {
                // 幂等 no-op：不发事件；响应回读真实票向（如反对态下取消赞同仍返回 DOWN）
                return respond(commentId, answerCommentVoteGateway.directionOf(commentId, userId));
            }

            VoteDirection resulting = action.resultingDirection();
            publishIfUpvoted(target, commentId, userId, resulting);
            log.info("回答评论投票: commentId={}, userId={}, vote={}", commentId, userId, resulting.wireValue());
            return respond(commentId, resulting);
        });
    }

    // ===== 内部辅助（全私有，不得互相调用 public 方法） =====

    /**
     * 校验链：账号可用（10005）→ 评论 / 回答 / 问题可见（20004）→ 二次拿问题标题 → 禁止自投（10001）。
     *
     * <p>{@code voteRef} 内部已校验「回答 PUBLISHED + 问题 PUBLISHED」，这里再取一次
     * {@code requirePublishedRef} 是为了拿标题快照做通知——{@code AnswerCommentRef}
     * 只带 questionId，不带 title。两次调用的顺序与改造前一致（锁定问题不拦投票）。
     */
    private Target validate(Long commentId, Long userId, VoteAction action) {
        userFacade.requireActiveUser(userId);
        AnswerCommentRef comment = answerCommentService.voteRef(commentId);
        QuestionRef question = questionService.requirePublishedRef(comment.questionId());
        // 自投禁止；撤票在四个动作中统一防御式检查（自己投不了自己，正常请求也不可能命中）
        if (comment.authorId().equals(userId)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "不能给自己的评论投票");
        }
        // 拉黑守卫放在最后（不泄漏非公开资源存在性）；撤票必须放行，否则互黑后无法收回历史投票
        if (!action.retract()) {
            contentBlockGuard.assertNotBlocked(userId, comment.authorId());
        }
        return new Target(comment, question);
    }

    /** 只有「变成赞同」才发通知：反对与撤票都不发（已落库的通知不撤回） */
    private void publishIfUpvoted(Target target, Long commentId, Long userId, VoteDirection to) {
        if (to != VoteDirection.UP) {
            return;
        }
        eventPublisher.publishEvent(new AnswerCommentVotedEvent(
                commentId,
                target.comment().answerId(),
                target.question().id(),
                target.question().title(),
                target.comment().authorId(),
                userId));
    }

    /** 响应计数以调整后重新查库的值为准（防并发漂移）；score 在 Java 侧算不落库 */
    private AnswerCommentVoteResponse respond(Long commentId, VoteDirection myVote) {
        VoteTally tally = answerCommentVoteGateway.tally(commentId);
        return new AnswerCommentVoteResponse(myVote.wireValue(), tally.upvoteCount(),
                tally.downvoteCount(), tally.score());
    }

    /** validate 的返回载体：评论引用 + 问题引用（通知标题快照 + answerId 深链用） */
    private record Target(AnswerCommentRef comment, QuestionRef question) {
    }
}
