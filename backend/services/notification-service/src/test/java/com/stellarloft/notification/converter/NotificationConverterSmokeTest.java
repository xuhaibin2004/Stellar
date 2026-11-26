package com.stellarloft.notification.converter;

import com.stellarloft.notification.entity.Message;
import com.stellarloft.notification.entity.Notification;
import com.stellarloft.notification.entity.NotificationPreference;
import com.stellarloft.notification.vo.MessageView;
import com.stellarloft.notification.vo.NotificationPreferenceResponse;
import com.stellarloft.notification.vo.NotificationResponse;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NotificationConverterSmokeTest {

    @Test
    void notificationMapsReadFlag() {
        Notification row = new Notification();
        row.setId(1L);
        row.setType("LIKE_POST");
        row.setContent("赞了你的帖子");
        row.setIsRead(1);

        NotificationResponse response = NotificationConverter.toResponse(row, null);

        assertTrue(response.isRead());
        assertEquals("LIKE_POST", response.type());
    }

    @Test
    void deletedMessageReturnsBlankContent() {
        Message message = new Message();
        message.setId(2L);
        message.setConversationId(3L);
        message.setSenderId(4L);
        message.setReceiverId(5L);
        message.setStatus(Message.STATUS_DELETED);
        message.setContent("secret");

        MessageView view = MessageConverter.toView(message);

        assertTrue(view.isDeleted());
        assertEquals("", view.content());
    }

    @Test
    void preferenceNullFlagMeansEnabled() {
        NotificationPreference row = new NotificationPreference();
        NotificationPreferenceResponse response = NotificationPreferenceConverter.toResponse(row);

        assertTrue(response.commentEnabled());
        assertEquals(0, NotificationPreferenceConverter.toFlag(null));
    }
}
