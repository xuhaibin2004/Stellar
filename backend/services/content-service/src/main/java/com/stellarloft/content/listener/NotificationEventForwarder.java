package com.stellarloft.content.listener;

import com.stellarloft.common.outbox.OutboxWriter;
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
import com.stellarloft.notification.api.NotificationEventTypes;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 通知事件 Outbox 记录器（content 侧）。
 *
 * <p>同步 {@link EventListener} 在业务事务内写 Outbox，事务回滚不会产生幽灵通知；
 * 投递失败由 relay 重试，不再依赖线程池与下游可用性。
 */
@Component
@RequiredArgsConstructor
public class NotificationEventForwarder {

    private final OutboxWriter outboxWriter;

    @EventListener
    public void onCommentCreated(CommentCreatedEvent event) {
        record(NotificationEventTypes.COMMENT_CREATED, event, event.recipientId());
    }

    @EventListener
    public void onPostLiked(PostLikedEvent event) {
        record(NotificationEventTypes.POST_LIKED, event, event.recipientId());
    }

    @EventListener
    public void onPostFavorited(PostFavoritedEvent event) {
        record(NotificationEventTypes.POST_FAVORITED, event, event.recipientId());
    }

    @EventListener
    public void onAnswerCreated(AnswerCreatedEvent event) {
        record(NotificationEventTypes.ANSWER_CREATED, event, event.recipientId());
    }

    @EventListener
    public void onAnswerAccepted(AnswerAcceptedEvent event) {
        record(NotificationEventTypes.ANSWER_ACCEPTED, event, event.recipientId());
    }

    @EventListener
    public void onCommentVoted(CommentVotedEvent event) {
        record(NotificationEventTypes.COMMENT_VOTED, event, event.recipientId());
    }

    @EventListener
    public void onAnswerVoted(AnswerVotedEvent event) {
        record(NotificationEventTypes.ANSWER_VOTED, event, event.recipientId());
    }

    @EventListener
    public void onAnswerCommentCreated(AnswerCommentCreatedEvent event) {
        record(NotificationEventTypes.ANSWER_COMMENT_CREATED, event, event.recipientId());
    }

    @EventListener
    public void onAnswerCommentVoted(AnswerCommentVotedEvent event) {
        record(NotificationEventTypes.ANSWER_COMMENT_VOTED, event, event.recipientId());
    }

    @EventListener
    public void onQuestionCommentCreated(QuestionCommentCreatedEvent event) {
        record(NotificationEventTypes.QUESTION_COMMENT_CREATED, event, event.recipientId());
    }

    @EventListener
    public void onQuestionCommentVoted(QuestionCommentVotedEvent event) {
        record(NotificationEventTypes.QUESTION_COMMENT_VOTED, event, event.recipientId());
    }

    @EventListener
    public void onMentioned(MentionEvent event) {
        outboxWriter.append("content", "NOTIFICATION_EVENT", NotificationEventTypes.MENTION,
                "notif:mention:" + event.targetType() + ":" + mentionTargetId(event), event);
    }

    private void record(String type, Object event, Long recipientId) {
        outboxWriter.append("content", "NOTIFICATION_EVENT", type,
                recipientId == null ? "notif:" + type : "notif:user:" + recipientId, event);
    }

    private static Long mentionTargetId(MentionEvent event) {
        if (event.postId() != null) {
            return event.postId();
        }
        if (event.questionId() != null) {
            return event.questionId();
        }
        if (event.answerId() != null) {
            return event.answerId();
        }
        if (event.commentId() != null) {
            return event.commentId();
        }
        if (event.answerCommentId() != null) {
            return event.answerCommentId();
        }
        return event.questionCommentId() == null ? 0L : event.questionCommentId();
    }
}
