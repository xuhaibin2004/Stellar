package com.stellarloft.notification.service;

import com.stellarloft.common.outbox.AfterCommitExecutor;
import com.stellarloft.content.event.AnswerAcceptedEvent;
import com.stellarloft.content.event.AnswerCommentCreatedEvent;
import com.stellarloft.content.event.AnswerCommentVotedEvent;
import com.stellarloft.content.event.AnswerCreatedEvent;
import com.stellarloft.content.event.AnswerVotedEvent;
import com.stellarloft.content.event.CommentCreatedEvent;
import com.stellarloft.content.event.CommentVotedEvent;
import com.stellarloft.content.event.MentionEvent;
import com.stellarloft.content.event.PostFavoritedEvent;
import com.stellarloft.content.event.PostLikedEvent;
import com.stellarloft.content.event.QuestionCommentCreatedEvent;
import com.stellarloft.content.event.QuestionCommentVotedEvent;
import com.stellarloft.governance.event.AccountPunishedEvent;
import com.stellarloft.governance.event.ContentModeratedEvent;
import com.stellarloft.governance.event.ContentReviewedEvent;
import com.stellarloft.governance.event.ReportResolvedEvent;
import com.stellarloft.identity.event.AccountPunishmentLiftedEvent;
import com.stellarloft.identity.event.BadgeAwardedEvent;
import com.stellarloft.identity.event.UserFollowedEvent;
import com.stellarloft.mail.api.MailCategoryRef;
import com.stellarloft.mail.api.MailTriggerDto;
import com.stellarloft.notification.client.NotificationMailClient;
import com.stellarloft.notification.map.NotificationEmailMapper;
import com.stellarloft.notification.vo.NotificationResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 跨服务通知事件的同步幂等处理器。
 *
 * <p>由内部端点调用：DB 写入在调用方事务内完成，邮件入队与 SSE 推送经
 * {@link AfterCommitExecutor} 移到提交后；任一步失败向上抛出，Outbox 会重试，
 * 消费端 Inbox 保证同一 event_id 只处理一次。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class NotificationEventProcessor {

    private final NotificationService notificationService;
    private final NotificationStreamService notificationStreamService;
    private final NotificationMailClient notificationMailClient;

    @Transactional
    public void process(String type, Object event) {
        switch (type) {
            case "COMMENT_CREATED" -> {
                CommentCreatedEvent e = (CommentCreatedEvent) event;
                push(e.recipientId(), notificationService.onCommentCreated(e));
            }
            case "POST_LIKED" -> {
                PostLikedEvent e = (PostLikedEvent) event;
                push(e.recipientId(), notificationService.onPostLiked(e));
            }
            case "POST_FAVORITED" -> {
                PostFavoritedEvent e = (PostFavoritedEvent) event;
                push(e.recipientId(), notificationService.onPostFavorited(e));
            }
            case "ANSWER_CREATED" -> {
                AnswerCreatedEvent e = (AnswerCreatedEvent) event;
                push(e.recipientId(), notificationService.onAnswerCreated(e));
            }
            case "ANSWER_ACCEPTED" -> {
                AnswerAcceptedEvent e = (AnswerAcceptedEvent) event;
                push(e.recipientId(), notificationService.onAnswerAccepted(e));
            }
            case "COMMENT_VOTED" -> {
                CommentVotedEvent e = (CommentVotedEvent) event;
                push(e.recipientId(), notificationService.onCommentVoted(e));
            }
            case "ANSWER_VOTED" -> {
                AnswerVotedEvent e = (AnswerVotedEvent) event;
                push(e.recipientId(), notificationService.onAnswerVoted(e));
            }
            case "ANSWER_COMMENT_CREATED" -> {
                AnswerCommentCreatedEvent e = (AnswerCommentCreatedEvent) event;
                push(e.recipientId(), notificationService.onAnswerCommentCreated(e));
            }
            case "ANSWER_COMMENT_VOTED" -> {
                AnswerCommentVotedEvent e = (AnswerCommentVotedEvent) event;
                push(e.recipientId(), notificationService.onAnswerCommentVoted(e));
            }
            case "QUESTION_COMMENT_CREATED" -> {
                QuestionCommentCreatedEvent e = (QuestionCommentCreatedEvent) event;
                push(e.recipientId(), notificationService.onQuestionCommentCreated(e));
            }
            case "QUESTION_COMMENT_VOTED" -> {
                QuestionCommentVotedEvent e = (QuestionCommentVotedEvent) event;
                push(e.recipientId(), notificationService.onQuestionCommentVoted(e));
            }
            case "USER_FOLLOWED" -> {
                UserFollowedEvent e = (UserFollowedEvent) event;
                push(e.followeeId(), notificationService.onUserFollowed(e));
            }
            case "BADGE_AWARDED" -> {
                BadgeAwardedEvent e = (BadgeAwardedEvent) event;
                push(e.userId(), notificationService.onBadgeAwarded(e));
            }
            case "CONTENT_REVIEWED" -> {
                ContentReviewedEvent e = (ContentReviewedEvent) event;
                push(e.authorId(), notificationService.onContentReviewed(e));
            }
            case "CONTENT_MODERATED" -> {
                ContentModeratedEvent e = (ContentModeratedEvent) event;
                push(e.recipientId(), notificationService.onContentModerated(e));
            }
            case "REPORT_RESOLVED" -> {
                ReportResolvedEvent e = (ReportResolvedEvent) event;
                push(e.reporterId(), notificationService.onReportResolved(e));
            }
            case "ACCOUNT_PUNISHED" -> {
                AccountPunishedEvent e = (AccountPunishedEvent) event;
                push(e.recipientId(), notificationService.onAccountPunished(e));
            }
            // 到期自动解封 / 解禁：走 push 时会经 NotificationEmailMapper.categoryOf 返回 null，
            // 因此只发站内信 + SSE，不重复发邮件（解封的邮件由 identity 走账号安全通道单独发）
            case "ACCOUNT_UNBANNED", "ACCOUNT_UNMUTED" -> {
                AccountPunishmentLiftedEvent e = (AccountPunishmentLiftedEvent) event;
                push(e.recipientId(), notificationService.onAccountPunishmentLifted(e));
            }
            case "MENTION" -> processMention((MentionEvent) event);
            default -> throw new IllegalArgumentException("未知通知事件类型: " + type);
        }
    }

    private void processMention(MentionEvent event) {
        for (Long recipientId : event.mentionedUserIds()) {
            NotificationResponse created = notificationService.onMentioned(event, recipientId);
            push(recipientId, created, MailCategoryRef.MENTION);
        }
    }

    private void push(Long recipientId, NotificationResponse created) {
        if (created == null) {
            return;
        }
        push(recipientId, created, NotificationEmailMapper.categoryOf(created.type()));
    }

    private void push(Long recipientId, NotificationResponse created, MailCategoryRef category) {
        if (created == null || recipientId == null) {
            return;
        }
        if (category != null) {
            AfterCommitExecutor.run("notification-email", () -> enqueueEmail(recipientId, created, category));
        }
        AfterCommitExecutor.run("notification-sse", () ->
                notificationStreamService.push(recipientId, created,
                        notificationService.countUnread(recipientId)));
    }

    private void enqueueEmail(Long recipientId, NotificationResponse created, MailCategoryRef category) {
        try {
            notificationMailClient.enqueue(new MailTriggerDto(recipientId, category, created.id(),
                    created.content(), NotificationEmailMapper.linkPathOf(created)));
        } catch (Exception e) {
            log.warn("邮件入队失败: notificationId={}, recipientId={}", created.id(), recipientId, e);
        }
    }
}
