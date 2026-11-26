package com.stellarloft.content.listener;

import com.stellarloft.common.outbox.OutboxWriter;
import com.stellarloft.content.event.AnswerAcceptedEvent;
import com.stellarloft.content.event.CommentCreatedEvent;
import com.stellarloft.content.event.MentionEvent;
import com.stellarloft.content.event.PostFavoritedEvent;
import com.stellarloft.content.event.PostLikedEvent;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NotificationEventForwarderTest {

    private final OutboxWriter outboxWriter = mock(OutboxWriter.class);
    private final NotificationEventForwarder forwarder = new NotificationEventForwarder(outboxWriter);

    @Test
    void recordsCommentCreatedWithRecipientAggregate() {
        forwarder.onCommentCreated(new CommentCreatedEvent(11L, "帖子标题", 22L, 33L, 44L, false));

        verify(outboxWriter).append("content", "NOTIFICATION_EVENT", "COMMENT_CREATED",
                "notif:user:22",
                new CommentCreatedEvent(11L, "帖子标题", 22L, 33L, 44L, false));
    }

    @Test
    void recordsLikeFavoriteAcceptAndMention() {
        forwarder.onPostLiked(new PostLikedEvent(1L, "标题", 2L, 3L));
        forwarder.onPostFavorited(new PostFavoritedEvent(1L, "标题", 2L, 3L));
        forwarder.onAnswerAccepted(new AnswerAcceptedEvent(4L, "问题", 5L, 6L, 2L));
        forwarder.onMentioned(new MentionEvent(3L, MentionEvent.TARGET_POST, 1L, null, null,
                null, null, null, "标题", List.of(2L)));

        ArgumentCaptor<Object> payloads = ArgumentCaptor.forClass(Object.class);
        verify(outboxWriter, times(4)).append(any(), any(), any(), any(), payloads.capture());
        assertThat(payloads.getAllValues()).hasSize(4);
        assertThat(payloads.getAllValues().get(3)).isInstanceOf(MentionEvent.class);
    }

    @Test
    void outboxFailurePropagates() {
        when(outboxWriter.append(any(), any(), any(), any(), any()))
                .thenThrow(new IllegalStateException("db down"));

        assertThatThrownBy(() -> forwarder.onPostLiked(new PostLikedEvent(1L, "标题", 2L, 3L)))
                .isInstanceOf(IllegalStateException.class);
    }
}
