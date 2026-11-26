package com.stellarloft.identity.client;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.identity.api.AccountExportBundle;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** notification-service 内部调用门面。 */
@Component
@RequiredArgsConstructor
public class NotificationAccountClient {

    private final NotificationAccountFeignApi api;

    public AccountExportBundle export(Long userId) {
        ApiResponse<AccountExportBundle> response = api.export(userId);
        if (response == null || response.code() != 0) {
            throw new BizException(ErrorCode.INTERNAL_ERROR, "通知导出失败");
        }
        return response.data();
    }

    public void purge(Long userId) {
        ApiResponse<Void> response = api.purge(userId);
        if (response == null || response.code() != 0) {
            throw new BizException(ErrorCode.INTERNAL_ERROR, "通知清理失败");
        }
    }
}
