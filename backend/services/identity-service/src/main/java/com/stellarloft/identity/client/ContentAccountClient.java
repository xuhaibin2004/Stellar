package com.stellarloft.identity.client;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.identity.api.AccountExportBundle;
import com.stellarloft.identity.api.ContentPurgeResult;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** content-service 内部调用门面：非零业务码统一转本地异常。 */
@Component
@RequiredArgsConstructor
public class ContentAccountClient {

    private final ContentAccountFeignApi api;

    public AccountExportBundle export(Long userId) {
        return require(api.export(userId), "内容导出失败");
    }

    public ContentPurgeResult purge(Long userId) {
        ContentPurgeResult result = require(api.purge(userId), "内容清理失败");
        if (result == null) {
            throw new BizException(ErrorCode.INTERNAL_ERROR, "内容清理失败");
        }
        return result;
    }

    private static <T> T require(ApiResponse<T> response, String message) {
        if (response == null || response.code() != 0) {
            throw new BizException(ErrorCode.INTERNAL_ERROR, message);
        }
        return response.data();
    }
}
