package com.stellarloft.notification.client;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.mail.api.DigestMailGroupDto;
import com.stellarloft.mail.api.DigestMailTriggerDto;
import com.stellarloft.mail.api.InternalDigestMailTriggerRequest;
import com.stellarloft.mail.api.InternalMailTriggerRequest;
import com.stellarloft.mail.api.MailCategoryRef;
import com.stellarloft.mail.api.MailTriggerDto;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NotificationMailFeignClientTest {

    private final NotificationMailFeignApi api = mock(NotificationMailFeignApi.class);
    private final NotificationMailFeignClient client = new NotificationMailFeignClient(api);

    @Test
    void mapsAndForwardsNotificationTrigger() {
        when(api.enqueueNotification(any())).thenReturn(ApiResponse.ok());

        client.enqueue(new MailTriggerDto(9L, MailCategoryRef.COMMENT, 77L, "有人评论了你", "/posts/1#comment-77"));

        ArgumentCaptor<InternalMailTriggerRequest> captor = ArgumentCaptor.forClass(InternalMailTriggerRequest.class);
        verify(api).enqueueNotification(captor.capture());
        assertThat(captor.getValue().recipientId()).isEqualTo(9L);
        assertThat(captor.getValue().category()).isEqualTo("COMMENT");
        assertThat(captor.getValue().notificationId()).isEqualTo(77L);
    }

    @Test
    void mapsAndForwardsDigestTrigger() {
        when(api.enqueueDigest(any())).thenReturn(ApiResponse.ok());
        LocalDateTime start = LocalDateTime.of(2026, 11, 20, 0, 0);
        LocalDateTime end = LocalDateTime.of(2026, 11, 21, 0, 0);

        client.enqueueDigest(new DigestMailTriggerDto(
                9L, 12L, 34L, "每日", start, end, 3, 2, 1,
                List.of(new DigestMailGroupDto("评论", 3, "你好", "/questions/22?answerComment=44#answer-33"),
                        new DigestMailGroupDto("举报", 1, "结果"))));

        ArgumentCaptor<InternalDigestMailTriggerRequest> captor =
                ArgumentCaptor.forClass(InternalDigestMailTriggerRequest.class);
        verify(api).enqueueDigest(captor.capture());
        assertThat(captor.getValue().digestId()).isEqualTo(12L);
        assertThat(captor.getValue().groups()).hasSize(2);
        assertThat(captor.getValue().groups().get(0).label()).isEqualTo("评论");
        assertThat(captor.getValue().groups().get(0).linkPath()).isEqualTo("/questions/22?answerComment=44#answer-33");
        // 兼容旧 3 参构造：无直达链接时 linkPath 透传为 null
        assertThat(captor.getValue().groups().get(1).linkPath()).isNull();
    }

    @Test
    void degradesGracefullyFailOpenWhenMailServiceThrowsOrReturnsError() {
        when(api.enqueueNotification(any())).thenThrow(new RuntimeException("mail down"));
        when(api.enqueueDigest(any())).thenReturn(ApiResponse.fail(ErrorCode.INTERNAL_ERROR));

        assertThatCode(() -> client.enqueue(new MailTriggerDto(9L, MailCategoryRef.MENTION, 1L, "hi", "/posts/1")))
                .doesNotThrowAnyException();
        assertThatCode(() -> client.enqueueDigest(new DigestMailTriggerDto(
                9L, 1L, 2L, "每日", LocalDateTime.now(), LocalDateTime.now(), 1, 1, 1, List.of())))
                .doesNotThrowAnyException();
    }
}
