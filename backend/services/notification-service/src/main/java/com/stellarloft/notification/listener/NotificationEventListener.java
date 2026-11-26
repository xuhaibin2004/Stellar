package com.stellarloft.notification.listener;

import com.stellarloft.content.event.CommentCreatedEvent;
import com.stellarloft.content.event.PostFavoritedEvent;
import com.stellarloft.content.event.PostLikedEvent;
import com.stellarloft.mail.api.MailCategoryRef;
import com.stellarloft.mail.api.MailTriggerDto;
import com.stellarloft.notification.client.NotificationMailClient;
import com.stellarloft.governance.event.AccountPunishedEvent;
import com.stellarloft.governance.event.ContentReviewedEvent;
import com.stellarloft.governance.event.ContentModeratedEvent;
import com.stellarloft.governance.event.ReportResolvedEvent;
import com.stellarloft.notification.vo.NotificationResponse;
import com.stellarloft.notification.service.NotificationService;
import com.stellarloft.notification.service.NotificationStreamService;
import com.stellarloft.content.event.AnswerCommentCreatedEvent;
import com.stellarloft.content.event.AnswerCommentVotedEvent;
import com.stellarloft.content.event.QuestionCommentCreatedEvent;
import com.stellarloft.content.event.QuestionCommentVotedEvent;
import com.stellarloft.content.event.CommentVotedEvent;
import com.stellarloft.content.event.AnswerAcceptedEvent;
import com.stellarloft.content.event.AnswerCreatedEvent;
import com.stellarloft.content.event.AnswerVotedEvent;
import com.stellarloft.identity.event.BadgeAwardedEvent;
import com.stellarloft.identity.event.UserFollowedEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import com.stellarloft.notification.map.NotificationEmailMapper;

/**
 * 通知事件监听器。
 *
 * <p>三道保险确保「通知不影响主流程」：
 * <ol>
 *   <li>AFTER_COMMIT：只在业务事务成功提交后才处理，业务回滚不会产生幽灵通知</li>
 *   <li>@Async：在通知线程池执行，主请求不等待</li>
 *   <li>catch 全异常只记 warn：通知写库/推送失败绝不回滚评论或点赞</li>
 * </ol>
 * 事务边界在 NotificationService 的方法上（异步线程里没有活动事务，REQUIRED 即新事务）。
 *
 * <p>邮件轮次新增：{@link #pushIfCreated} 内先入队邮件、再推 SSE。邮件入队失败只记 warn，
 * 不影响站内通知；@提醒 由 {@code MentionNotificationListener} 独立处理，这里不涉及。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class NotificationEventListener {

    private final NotificationService notificationService;
    private final NotificationStreamService notificationStreamService;
    /** 邮件轮次新增：站内通知镜像成邮件；mail 模块不反向依赖 notification */
    private final NotificationMailClient notificationMailClient;

    @Async("notificationExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onCommentCreated(CommentCreatedEvent event) {
        try {
            NotificationResponse created = notificationService.onCommentCreated(event);
            pushIfCreated(event.recipientId(), created);
        } catch (Exception e) {
            // 不打印评论正文，只记录定位信息
            log.warn("评论通知处理失败: postId={}, commentId={}", event.postId(), event.commentId(), e);
        }
    }

    @Async("notificationExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onAnswerCommentCreated(AnswerCommentCreatedEvent event) {
        try {
            NotificationResponse created = notificationService.onAnswerCommentCreated(event);
            pushIfCreated(event.recipientId(), created);
        } catch (Exception e) {
            // 不打印评论正文，只记录定位信息
            log.warn("回答评论通知处理失败: answerCommentId={}, recipientId={}",
                    event.commentId(), event.recipientId(), e);
        }
    }

    @Async("notificationExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onQuestionCommentCreated(QuestionCommentCreatedEvent event) {
        try {
            NotificationResponse created = notificationService.onQuestionCommentCreated(event);
            pushIfCreated(event.recipientId(), created);
        } catch (Exception e) {
            // 不打印评论正文，只记录定位信息
            log.warn("问题评论通知处理失败: questionCommentId={}, recipientId={}",
                    event.commentId(), event.recipientId(), e);
        }
    }

    @Async("notificationExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onPostLiked(PostLikedEvent event) {
        try {
            NotificationResponse created = notificationService.onPostLiked(event);
            pushIfCreated(event.recipientId(), created);
        } catch (Exception e) {
            log.warn("点赞通知处理失败: postId={}, actorId={}", event.postId(), event.actorId(), e);
        }
    }

    @Async("notificationExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onPostFavorited(PostFavoritedEvent event) {
        try {
            NotificationResponse created = notificationService.onPostFavorited(event);
            pushIfCreated(event.recipientId(), created);
        } catch (Exception e) {
            log.warn("收藏通知处理失败: postId={}, actorId={}", event.postId(), event.actorId(), e);
        }
    }

    @Async("notificationExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onAnswerCreated(AnswerCreatedEvent event) {
        try {
            NotificationResponse created = notificationService.onAnswerCreated(event);
            pushIfCreated(event.recipientId(), created);
        } catch (Exception e) {
            // 不打印回答正文，只记录定位信息
            log.warn("回答通知处理失败: questionId={}, answerId={}", event.questionId(), event.answerId(), e);
        }
    }

    @Async("notificationExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onAnswerVoted(AnswerVotedEvent event) {
        try {
            NotificationResponse created = notificationService.onAnswerVoted(event);
            pushIfCreated(event.recipientId(), created);
        } catch (Exception e) {
            log.warn("回答赞同通知处理失败: answerId={}, actorId={}", event.answerId(), event.actorId(), e);
        }
    }

    @Async("notificationExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onAnswerCommentVoted(AnswerCommentVotedEvent event) {
        try {
            NotificationResponse created = notificationService.onAnswerCommentVoted(event);
            pushIfCreated(event.recipientId(), created);
        } catch (Exception e) {
            log.warn("回答评论赞同通知处理失败: commentId={}, actorId={}", event.commentId(), event.actorId(), e);
        }
    }

    @Async("notificationExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onQuestionCommentVoted(QuestionCommentVotedEvent event) {
        try {
            NotificationResponse created = notificationService.onQuestionCommentVoted(event);
            pushIfCreated(event.recipientId(), created);
        } catch (Exception e) {
            log.warn("问题评论赞同通知处理失败: commentId={}, actorId={}", event.commentId(), event.actorId(), e);
        }
    }

    @Async("notificationExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onCommentVoted(CommentVotedEvent event) {
        try {
            NotificationResponse created = notificationService.onCommentVoted(event);
            pushIfCreated(event.recipientId(), created);
        } catch (Exception e) {
            log.warn("帖子评论赞同通知处理失败: commentId={}, actorId={}", event.commentId(), event.actorId(), e);
        }
    }

    @Async("notificationExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onAnswerAccepted(AnswerAcceptedEvent event) {
        try {
            NotificationResponse created = notificationService.onAnswerAccepted(event);
            pushIfCreated(event.recipientId(), created);
        } catch (Exception e) {
            log.warn("采纳通知处理失败: questionId={}, answerId={}", event.questionId(), event.answerId(), e);
        }
    }

    @Async("notificationExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onUserFollowed(UserFollowedEvent event) {
        try {
            NotificationResponse created = notificationService.onUserFollowed(event);
            pushIfCreated(event.followeeId(), created);
        } catch (Exception e) {
            log.warn("关注通知处理失败: followerId={}, followeeId={}", event.followerId(), event.followeeId(), e);
        }
    }

    @Async("notificationExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onReportResolved(ReportResolvedEvent event) {
        try {
            NotificationResponse created = notificationService.onReportResolved(event);
            pushIfCreated(event.reporterId(), created);
        } catch (Exception e) {
            log.warn("举报处理通知失败: reportId={}, reporterId={}", event.reportId(), event.reporterId(), e);
        }
    }

    @Async("notificationExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onContentModerated(ContentModeratedEvent event) {
        try {
            NotificationResponse created = notificationService.onContentModerated(event);
            pushIfCreated(event.recipientId(), created);
        } catch (Exception e) {
            // 不打印内容正文与标题，只记录定位信息
            log.warn("内容处置通知失败: targetType={}, actorId={}", event.targetType(), event.actorId(), e);
        }
    }

    @Async("notificationExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onContentReviewed(ContentReviewedEvent event) {
        try {
            NotificationResponse created = notificationService.onContentReviewed(event);
            pushIfCreated(event.authorId(), created);
        } catch (Exception e) {
            // 不打印驳回原因（可能含用户隐私），只记录定位信息
            log.warn("审核通知失败: authorId={}, approved={}", event.authorId(), event.approved(), e);
        }
    }

    @Async("notificationExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onAccountPunished(AccountPunishedEvent event) {
        try {
            NotificationResponse created = notificationService.onAccountPunished(event);
            pushIfCreated(event.recipientId(), created);
        } catch (Exception e) {
            // 不打印处罚原因（可能含用户隐私），只记录定位信息
            log.warn("处罚通知失败: recipientId={}, banned={}", event.recipientId(), event.banned(), e);
        }
    }

    @Async("notificationExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onBadgeAwarded(BadgeAwardedEvent event) {
        try {
            NotificationResponse created = notificationService.onBadgeAwarded(event);
            pushIfCreated(event.userId(), created);
        } catch (Exception e) {
            log.warn("徽章通知失败: userId={}, code={}", event.userId(), event.badgeCode(), e);
        }
    }

    /** created 为 null 表示被去重或自己触发自己，不需要推送 */
    private void pushIfCreated(Long recipientId, NotificationResponse created) {
        if (created == null) {
            return;
        }
        // 先入队邮件：enqueueEmail 内部吞异常，即使后面 SSE 失败，邮件也已入队
        enqueueEmail(recipientId, created);
        // 推送失败不影响落库：push 内部已吞掉连接异常
        notificationStreamService.push(recipientId, created, notificationService.countUnread(recipientId));
    }

    /**
     * 站内通知 → 邮件 outbox。
     *
     * <p>失败只记 warn：此刻站内通知已提交，邮件是附加通道，不能反过来影响业务。
     * 不发邮件的类型（点赞 / 收藏 / 徽章 / 摘要 / 系统）由 {@link NotificationEmailMapper} 返回 null。
     */
    private void enqueueEmail(Long recipientId, NotificationResponse created) {
        MailCategoryRef category = NotificationEmailMapper.categoryOf(created.type());
        if (category == null) {
            return;
        }
        try {
            notificationMailClient.enqueue(new MailTriggerDto(recipientId, category, created.id(),
                    created.content(), NotificationEmailMapper.linkPathOf(created)));
        } catch (Exception e) {
            log.warn("邮件入队失败: notificationId={}, recipientId={}", created.id(), recipientId, e);
        }
    }
}
