package com.stellarloft.content.service.answer.command;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.content.service.AnswerService;
import com.stellarloft.content.service.QuestionService;
import com.stellarloft.content.vo.AnswerRef;
import com.stellarloft.content.vo.AnswerVoteResponse;
import com.stellarloft.content.vo.QuestionRef;
import com.stellarloft.content.event.AnswerVotedEvent;
import com.stellarloft.content.gateway.AnswerVoteGateway;
import com.stellarloft.content.domain.vo.VoteDirection;
import com.stellarloft.content.domain.vo.VoteTally;
import com.stellarloft.content.domain.service.VoteReputationPolicy;
import com.stellarloft.identity.api.ReputationAction;
import com.stellarloft.content.client.UserFacade;
import com.stellarloft.content.listener.UserInteractionSyncEvent;
import com.stellarloft.content.support.ContentBlockGuard;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DeadlockLoserDataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * 回答投票。语义逐条对照改造前的 {@code AnswerVoteServiceImpl}：
 * requireActiveUser（禁用 / 封禁 403/10005）→ 可见性（404/20004）→ 自投禁止（400/10001）→
 * 条件 SQL 幂等 / 切换 → 原子计数 → 声望 / 事件（只在行状态变化时）。
 *
 * <p><b>单入口 + 全私有辅助</b>：只有一个 {@code public} 方法，其余都是 {@code private}。
 * 这样 {@code @Transactional} 一定作用在 CGLIB 代理入口上——改造前四个 public 方法各自
 * 标注事务，一旦有方法互相调用就会绕过代理，事务静默失效。
 *
 * <p><b>隔离级别使用 {@link Isolation#READ_COMMITTED}</b>。回答投票与三个评论投票共用
 * 「条件切换 UPDATE + INSERT IGNORE」模式；RR 下反向切换未命中间隙锁与插入意向锁会并发死锁。
 * RC 同时让幂等 no-op 分支的重查读到赢家已提交的票态与计数。
 *
 * <p>并发口径不变：同一 (answer, user) 由 {@code uk_answer_user} + 条件 UPDATE / INSERT IGNORE
 * 串行化；计数由 {@code adjustVoteCount} 原子 SQL 维护，不引入行锁（与帖子点赞计数同口径）。
 */
@Slf4j
@Component
public class AnswerVoteCmdExe {

    private final AnswerVoteGateway answerVoteGateway;
    /** 回答可见性入口；P6 落地 AnswerGateway 后替换 */
    private final AnswerService answerService;
    /** 问题可见性入口；问答域后续切片替换 */
    private final QuestionService questionService;
    private final UserFacade userFacade;
    private final ApplicationEventPublisher eventPublisher;
    private final TransactionTemplate readCommittedTx;
    /** 拉黑扩域（P0）：投票前的双向拦截，fail-closed；撤票不拦 */
    private final ContentBlockGuard contentBlockGuard;

    /** 死锁/锁等待超时的瞬态重试上限；RC 已从语义上消除大部分冲突，仅作兜底。 */
    private static final int LOCK_MAX_ATTEMPTS = 3;

    public AnswerVoteCmdExe(AnswerVoteGateway answerVoteGateway,
                            AnswerService answerService,
                            QuestionService questionService,
                            UserFacade userFacade,
                            ApplicationEventPublisher eventPublisher,
                            PlatformTransactionManager transactionManager,
                            ContentBlockGuard contentBlockGuard) {
        this.answerVoteGateway = answerVoteGateway;
        this.answerService = answerService;
        this.questionService = questionService;
        this.userFacade = userFacade;
        this.eventPublisher = eventPublisher;
        this.contentBlockGuard = contentBlockGuard;
        this.readCommittedTx = new TransactionTemplate(transactionManager);
        this.readCommittedTx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    /**
     * 执行一次投票动作。
     *
     * <p>前置用户状态与目标可见性校验在事务外完成；投票与计数切换包裹在短事务内；
     * 声望调整由 {@code AFTER_COMMIT} 异步转发到 identity-service（PERF-01）。
     *
     * @return 操作后的票向与重新读库的计数
     */
    public AnswerVoteResponse execute(AnswerVoteCmd cmd) {
        Long answerId = cmd.answerId();
        Long userId = cmd.userId();
        VoteAction action = cmd.action();

        Target target = validate(answerId, userId, action);

        return executeWithDeadlockRetry(() -> readCommittedTx.execute(status -> {
            Optional<VoteDirection> from = action.retract()
                    ? answerVoteGateway.retract(answerId, userId, action.direction())
                    : answerVoteGateway.cast(answerId, userId, action.direction());

            if (from.isEmpty()) {
                // 幂等 no-op：不记账、不发事件；响应回读真实票向（如反对态下取消赞同仍返回 DOWN）
                return respond(answerId, answerVoteGateway.directionOf(answerId, userId));
            }

            VoteDirection resulting = action.resultingDirection();
            settleReputation(target.answer().authorId(), answerId, from.get(), resulting);
            publishIfUpvoted(target, answerId, userId, resulting);
            log.info("回答投票: answerId={}, userId={}, vote={}", answerId, userId, resulting.wireValue());
            return respond(answerId, resulting);
        }));
    }

    // ===== 内部辅助（全私有，不得互相调用 public 方法） =====

    /**
     * 校验链：账号可用（10005）→ 回答公开（20004）→ 问题可见（20004）→ 禁止自投（10001）
     * → 拉黑（20005，仅投票不撤票）。
     *
     * <p>顺序刻意把拉黑放在最后：前面几条决定「这个内容对当前用户是否可见」，
     * 提前校验拉黑会因「已拉黑」提前返回而泄漏非公开回答的存在性。
     */
    private Target validate(Long answerId, Long userId, VoteAction action) {
        userFacade.requireActiveUser(userId);
        AnswerRef answer = answerService.voteRef(answerId);
        QuestionRef question = questionService.requirePublishedRef(answer.questionId());
        // 自投禁止；撤票天然不可能命中（自己投不了自己），四个动作统一防御式检查
        if (answer.authorId().equals(userId)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "不能给自己的回答投票");
        }
        // 撤票（cancelUpvote / cancelDownvote）必须放行：否则互黑后无法收回历史投票
        if (!action.retract()) {
            contentBlockGuard.assertNotBlocked(userId, answer.authorId());
        }
        return new Target(answer, question);
    }

    /** 声望结算：由策略决定记不记账，写入提交后异步同步事件 */
    private void settleReputation(Long authorId, Long answerId, VoteDirection from, VoteDirection to) {
        Optional<ReputationAction> settlement = VoteReputationPolicy.settlementOf(from, to);
        settlement.ifPresent(action -> eventPublisher.publishEvent(new UserInteractionSyncEvent(List.of(
                new UserInteractionSyncEvent.AdjustReputation(authorId, action, "ANSWER", answerId)
        ))));
    }

    /** 只有「变成赞同」才发通知：反对与撤票都不通知（已落库的通知不撤回） */
    private void publishIfUpvoted(Target target, Long answerId, Long userId, VoteDirection to) {
        if (to != VoteDirection.UP) {
            return;
        }
        eventPublisher.publishEvent(new AnswerVotedEvent(answerId, target.question().id(),
                target.question().title(), target.answer().authorId(), userId));
    }

    /** 响应计数以调整后重新查库的值为准（防并发漂移）；score 在 Java 侧算不落库 */
    private AnswerVoteResponse respond(Long answerId, VoteDirection myVote) {
        VoteTally tally = answerVoteGateway.tally(answerId);
        return new AnswerVoteResponse(myVote.wireValue(), tally.upvoteCount(),
                tally.downvoteCount(), tally.score());
    }

    /** validate 的返回载体：回答引用 + 问题引用（通知标题快照用） */
    private record Target(AnswerRef answer, QuestionRef question) {
    }

    private static <T> T executeWithDeadlockRetry(Supplier<T> action) {
        for (int attempt = 1; attempt <= LOCK_MAX_ATTEMPTS; attempt++) {
            try {
                return action.get();
            } catch (DeadlockLoserDataAccessException | CannotAcquireLockException e) {
                if (attempt >= LOCK_MAX_ATTEMPTS) {
                    throw e;
                }
                log.warn("回答投票遇到锁冲突，准备重试: attempt={}", attempt);
            }
        }
        throw new IllegalStateException("unreachable");
    }
}
