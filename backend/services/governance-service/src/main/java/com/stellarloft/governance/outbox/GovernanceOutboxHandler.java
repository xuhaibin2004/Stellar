package com.stellarloft.governance.outbox;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.outbox.OutboxDispatchException;
import com.stellarloft.common.outbox.OutboxHandler;
import com.stellarloft.common.outbox.OutboxMessage;
import com.stellarloft.governance.client.NotificationEventFeignApi;
import com.stellarloft.notification.api.NotificationEventEnvelope;
import feign.FeignException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * governance 生产 Outbox 的分发器。
 */
@Component
@RequiredArgsConstructor
public class GovernanceOutboxHandler implements OutboxHandler {

    private final NotificationEventFeignApi notificationEventFeignApi;

    @Override
    public void dispatch(OutboxMessage message) {
        if (!"NOTIFICATION_EVENT".equals(message.getTopic())) {
            throw OutboxDispatchException.permanent("未知 Outbox topic: " + message.getTopic());
        }
        try {
            ApiResponse<Boolean> response = notificationEventFeignApi.forward(
                    new NotificationEventEnvelope(message.getEventId(), message.getEventType(), message.getPayload()));
            if (response == null || response.code() != ErrorCode.SUCCESS.getCode()) {
                throw OutboxDispatchException.permanent("通知事件未受理: "
                        + (response == null ? "null" : response.code() + "/" + response.message()));
            }
            if (!Boolean.TRUE.equals(response.data())) {
                throw OutboxDispatchException.permanent("通知事件被忽略（类型未知或载荷非法）");
            }
        } catch (FeignException e) {
            int status = e.status();
            if (status == 429 || status == 0 || status >= 500) {
                throw OutboxDispatchException.retryable("下游暂不可用: status=" + status);
            }
            throw OutboxDispatchException.permanent("下游拒绝请求: status=" + status);
        }
    }
}
