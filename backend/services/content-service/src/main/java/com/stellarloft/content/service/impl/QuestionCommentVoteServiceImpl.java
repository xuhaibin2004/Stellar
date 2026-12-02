package com.stellarloft.content.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.content.vo.QuestionCommentRef;
import com.stellarloft.content.entity.QuestionComment;
import com.stellarloft.content.event.QuestionCommentVotedEvent;
import com.stellarloft.content.map.QuestionCommentMapper;
import com.stellarloft.content.service.QuestionCommentService;
import com.stellarloft.content.vo.QuestionCommentVoteResponse;
import com.stellarloft.content.entity.QuestionCommentVote;
import com.stellarloft.content.map.QuestionCommentVoteMapper;
import com.stellarloft.content.service.QuestionCommentVoteService;
import com.stellarloft.content.vo.QuestionRef;
import com.stellarloft.content.service.QuestionService;
import com.stellarloft.content.client.UserFacade;
import com.stellarloft.content.support.ContentBlockGuard;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.support.TransactionTemplate;
import com.stellarloft.content.support.DeadlockRetrySupport;

/**
 * 问题评论投票实现：镜像 {@code AnswerCommentVoteCmdExe} 的条件 SQL / 幂等 / 切换 / 自投校验，
 * 但不写入声望账本（取舍 277），且仅赞同通知评论作者（取舍 278）。
 *
 * <p>使用 {@link Isolation#READ_COMMITTED}：round-21 实录 REPEATABLE READ 下「反向切换 UPDATE 未命中间隙锁 +
 * INSERT IGNORE 插入意向锁」会并发死锁，本轮从第一天起直接声明（取舍 276）。
 */
@Slf4j
@Service
public class QuestionCommentVoteServiceImpl implements QuestionCommentVoteService {

    public static final String VOTE_UP = "UP";
    public static final String VOTE_DOWN = "DOWN";
    public static final String VOTE_NONE = "NONE";

    private final QuestionCommentVoteMapper questionCommentVoteMapper;
    private final QuestionCommentMapper questionCommentMapper;
    private final QuestionCommentService questionCommentService;
    private final QuestionService questionService;
    private final UserFacade userService;
    private final ApplicationEventPublisher eventPublisher;
    private final TransactionTemplate readCommittedTx;
    /** 拉黑扩域（P0）：投票前的双向拦截，fail-closed；撤票不拦 */
    private final ContentBlockGuard contentBlockGuard;

    public QuestionCommentVoteServiceImpl(QuestionCommentVoteMapper questionCommentVoteMapper,
                                          QuestionCommentMapper questionCommentMapper,
                                          QuestionCommentService questionCommentService,
                                          QuestionService questionService,
                                          UserFacade userService,
                                          ApplicationEventPublisher eventPublisher,
                                          PlatformTransactionManager transactionManager,
                                          ContentBlockGuard contentBlockGuard) {
        this.questionCommentVoteMapper = questionCommentVoteMapper;
        this.questionCommentMapper = questionCommentMapper;
        this.questionCommentService = questionCommentService;
        this.questionService = questionService;
        this.userService = userService;
        this.eventPublisher = eventPublisher;
        this.contentBlockGuard = contentBlockGuard;
        this.readCommittedTx = new TransactionTemplate(transactionManager);
        this.readCommittedTx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    @Override
    public QuestionCommentVoteResponse upvote(Long commentId, Long userId) {
        Target target = validate(commentId, userId, true);
        return DeadlockRetrySupport.execute(readCommittedTx, status -> {
            boolean changed = applyUpvote(commentId, userId);
            if (changed) {
                eventPublisher.publishEvent(new QuestionCommentVotedEvent(
                        commentId,
                        target.comment().questionId(),
                        target.question().title(),
                        target.comment().authorId(),
                        userId));
                log.info("问题评论投票: commentId={}, userId={}, vote={}", commentId, userId, VOTE_UP);
            }
            return respond(commentId, changed ? VOTE_UP : currentVoteOf(commentId, userId));
        });
    }

    @Override
    public QuestionCommentVoteResponse cancelUpvote(Long commentId, Long userId) {
        validate(commentId, userId, false);
        return DeadlockRetrySupport.execute(readCommittedTx, status -> {
            boolean changed = questionCommentVoteMapper.deleteUpvote(commentId, userId) > 0;
            if (changed) {
                questionCommentMapper.adjustVoteCount(commentId, -1, 0);
                log.info("问题评论投票: commentId={}, userId={}, vote={}", commentId, userId, VOTE_NONE);
            }
            return respond(commentId, changed ? VOTE_NONE : currentVoteOf(commentId, userId));
        });
    }

    @Override
    public QuestionCommentVoteResponse downvote(Long commentId, Long userId) {
        validate(commentId, userId, true);
        return DeadlockRetrySupport.execute(readCommittedTx, status -> {
            boolean changed = applyDownvote(commentId, userId);
            if (changed) {
                log.info("问题评论投票: commentId={}, userId={}, vote={}", commentId, userId, VOTE_DOWN);
            }
            return respond(commentId, changed ? VOTE_DOWN : currentVoteOf(commentId, userId));
        });
    }

    @Override
    public QuestionCommentVoteResponse cancelDownvote(Long commentId, Long userId) {
        validate(commentId, userId, false);
        return DeadlockRetrySupport.execute(readCommittedTx, status -> {
            boolean changed = questionCommentVoteMapper.deleteDownvote(commentId, userId) > 0;
            if (changed) {
                questionCommentMapper.adjustVoteCount(commentId, 0, -1);
                log.info("问题评论投票: commentId={}, userId={}, vote={}", commentId, userId, VOTE_NONE);
            }
            return respond(commentId, changed ? VOTE_NONE : currentVoteOf(commentId, userId));
        });
    }

    // ===== 内部辅助 =====

    /**
     * 校验链：账号可用（10005）→ 评论 / 问题可见（20004）→ 二次拿问题标题（忽略 locked）
     * → 禁止自投（10001）→ 拉黑（20005）。
     *
     * <p>拉黑守卫放在最后，且只在真正投票时执行：{@code cancelUpvote} / {@code cancelDownvote}
     * 必须放行，否则互黑后用户无法收回历史投票。
     */
    private Target validate(Long commentId, Long userId, boolean voting) {
        userService.requireActiveUser(userId);
        QuestionCommentRef comment = questionCommentService.voteRef(commentId);
        QuestionRef question = questionService.requirePublishedRef(comment.questionId());
        // 自投禁止；取消在四个方法中统一防御式检查（自己投不了自己，正常请求也不可能命中）
        if (comment.authorId().equals(userId)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "不能给自己的评论投票");
        }
        if (voting) {
            contentBlockGuard.assertNotBlocked(userId, comment.authorId());
        }
        return new Target(comment, question);
    }

    /** 赞同 = 先切换（反对 → 赞同）再幂等插入；计数 +1/-1 或 +1/0 */
    private boolean applyUpvote(Long commentId, Long userId) {
        if (questionCommentVoteMapper.switchToUpvote(commentId, userId) > 0) {
            questionCommentMapper.adjustVoteCount(commentId, 1, -1);
            return true;
        }
        if (questionCommentVoteMapper.insertUpvoteIfAbsent(IdWorker.getId(), commentId, userId) > 0) {
            questionCommentMapper.adjustVoteCount(commentId, 1, 0);
            return true;
        }
        // 重复赞同：幂等 no-op，不发事件
        return false;
    }

    /** 反对 = 先切换（赞同 → 反对）再幂等插入；任何分支均不发事件 */
    private boolean applyDownvote(Long commentId, Long userId) {
        if (questionCommentVoteMapper.switchToDownvote(commentId, userId) > 0) {
            questionCommentMapper.adjustVoteCount(commentId, -1, 1);
            return true;
        }
        if (questionCommentVoteMapper.insertDownvoteIfAbsent(IdWorker.getId(), commentId, userId) > 0) {
            questionCommentMapper.adjustVoteCount(commentId, 0, 1);
            return true;
        }
        return false;
    }

    /** 当前投票方向（no-op 分支的 myVote 取实际行状态） */
    private String currentVoteOf(Long commentId, Long userId) {
        QuestionCommentVote row = questionCommentVoteMapper.selectOne(new LambdaQueryWrapper<QuestionCommentVote>()
                .eq(QuestionCommentVote::getQuestionCommentId, commentId)
                .eq(QuestionCommentVote::getUserId, userId));
        if (row == null || row.getValue() == null) {
            return VOTE_NONE;
        }
        return row.getValue() == 1 ? VOTE_UP : VOTE_DOWN;
    }

    /** 响应计数以调整后重新查库的值为准（防并发漂移）；score 在 Java 侧计算不落库 */
    private QuestionCommentVoteResponse respond(Long commentId, String myVote) {
        QuestionComment comment = questionCommentMapper.selectById(commentId);
        int up = comment == null || comment.getUpvoteCount() == null ? 0 : comment.getUpvoteCount();
        int down = comment == null || comment.getDownvoteCount() == null ? 0 : comment.getDownvoteCount();
        return new QuestionCommentVoteResponse(myVote, up, down, up - down);
    }

    /** validate 的返回载体：评论引用 + 问题引用（通知标题快照用） */
    private record Target(QuestionCommentRef comment, QuestionRef question) {
    }
}
