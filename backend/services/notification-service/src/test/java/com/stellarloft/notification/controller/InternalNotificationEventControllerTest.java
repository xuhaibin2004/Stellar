package com.stellarloft.notification.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.outbox.InboxGuard;
import com.stellarloft.content.event.CommentCreatedEvent;
import com.stellarloft.content.event.PostLikedEvent;
import com.stellarloft.governance.event.AnnouncementPopupEvent;
import com.stellarloft.identity.event.UserFollowedEvent;
import com.stellarloft.notification.api.NotificationEventEnvelope;
import com.stellarloft.notification.api.NotificationEventTypes;
import com.stellarloft.notification.service.NotificationEventProcessor;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class InternalNotificationEventControllerTest {

    private final ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
    private final NotificationEventProcessor processor = mock(NotificationEventProcessor.class);
    private final InboxGuard inboxGuard = mock(InboxGuard.class);
    private final InternalNotificationEventController controller =
            new InternalNotificationEventController(objectMapper, processor, inboxGuard);

    private void letInboxRun() {
        doAnswer(invocation -> {
            Runnable action = invocation.getArgument(2);
            action.run();
            return null;
        }).when(inboxGuard).execute(any(), any(), any(Runnable.class));
    }

    @Test
    void processesCommentCreatedEventWithEventId() throws Exception {
        letInboxRun();
        CommentCreatedEvent source = new CommentCreatedEvent(11L, "帖子标题", 22L, 33L, 44L, true);
        NotificationEventEnvelope envelope = new NotificationEventEnvelope(
                "event-1", NotificationEventTypes.COMMENT_CREATED, objectMapper.writeValueAsString(source));

        ApiResponse<Boolean> response = controller.forward(envelope);

        assertThat(response.code()).isZero();
        assertThat(response.data()).isTrue();
        ArgumentCaptor<Object> captor = ArgumentCaptor.forClass(Object.class);
        verify(processor).process(eq(NotificationEventTypes.COMMENT_CREATED), captor.capture());
        assertThat(captor.getValue()).isInstanceOfSatisfying(CommentCreatedEvent.class,
                event -> assertThat(event.recipientId()).isEqualTo(22L));
        verify(inboxGuard).execute(eq("notification"), eq("event-1"), any(Runnable.class));
    }

    @Test
    void processesAnnouncementPopupEventWithDeserializedRecord() throws Exception {
        letInboxRun();
        AnnouncementPopupEvent source = new AnnouncementPopupEvent(1L, "维护公告", "摘要", "# 正文",
                "IMPORTANT", true, LocalDateTime.now(), null);
        NotificationEventEnvelope envelope = new NotificationEventEnvelope(
                "event-9", NotificationEventTypes.ANNOUNCEMENT_POPUP, objectMapper.writeValueAsString(source));

        ApiResponse<Boolean> response = controller.forward(envelope);

        assertThat(response.code()).isZero();
        assertThat(response.data()).isTrue();
        ArgumentCaptor<Object> captor = ArgumentCaptor.forClass(Object.class);
        verify(processor).process(eq(NotificationEventTypes.ANNOUNCEMENT_POPUP), captor.capture());
        assertThat(captor.getValue()).isInstanceOfSatisfying(AnnouncementPopupEvent.class,
                event -> {
                    assertThat(event.announcementId()).isEqualTo(1L);
                    assertThat(event.title()).isEqualTo("维护公告");
                    assertThat(event.pinned()).isTrue();
                    assertThat(event.publishedAt()).isEqualTo(source.publishedAt());
                });
        verify(inboxGuard).execute(eq("notification"), eq("event-9"), any(Runnable.class));
    }

    @Test
    void duplicateEventIsSkippedByInbox() throws Exception {
        // 模拟 InboxGuard 命中重复事件：不执行动作
        UserFollowedEvent source = new UserFollowedEvent(1L, 2L);
        NotificationEventEnvelope envelope = new NotificationEventEnvelope(
                "event-1", NotificationEventTypes.USER_FOLLOWED, objectMapper.writeValueAsString(source));

        ApiResponse<Boolean> response = controller.forward(envelope);

        assertThat(response.data()).isTrue();
        verify(processor, never()).process(any(), any());
    }

    @Test
    void ignoresUnknownTypeWithoutProcessing() {
        NotificationEventEnvelope envelope = new NotificationEventEnvelope("event-1", "NOT_A_TYPE", "{}");

        ApiResponse<Boolean> response = controller.forward(envelope);

        assertThat(response.data()).isFalse();
        verify(processor, never()).process(any(), any());
    }

    @Test
    void ignoresMalformedPayloadWithoutProcessing() {
        NotificationEventEnvelope envelope = new NotificationEventEnvelope(
                "event-1", NotificationEventTypes.POST_LIKED, "{not-json");

        ApiResponse<Boolean> response = controller.forward(envelope);

        assertThat(response.data()).isFalse();
        verify(processor, never()).process(any(), any());
    }
}
