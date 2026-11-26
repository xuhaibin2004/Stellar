package com.stellarloft.common.remote;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link RemoteErrors} 的单元测试：内部服务错误响应 → 本地业务异常的还原规则。
 */
class RemoteErrorsTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void restoresBusinessCodeFromResponseBody() {
        BizException e = RemoteErrors.toBizException(404,
                "{\"code\":20004,\"message\":\"用户不存在\",\"data\":null}", objectMapper);

        assertThat(e.getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND);
        assertThat(e.getMessage()).isEqualTo("用户不存在");
    }

    @Test
    void fallsBackToInternalErrorWhenBodyIsNotJson() {
        BizException e = RemoteErrors.toBizException(502, "<html>bad gateway</html>", objectMapper);

        assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INTERNAL_ERROR);
        assertThat(e.getMessage()).contains("502");
    }

    @Test
    void fallsBackToInternalErrorWhenBodyIsBlank() {
        BizException e = RemoteErrors.toBizException(503, "   ", objectMapper);

        assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INTERNAL_ERROR);
        assertThat(e.getMessage()).contains("503");
    }

    @Test
    void fallsBackToInternalErrorWhenCodeIsUnknown() {
        // 99999 不在枚举里 → ErrorCode.of 回落 INTERNAL_ERROR，但仍保留远端 message
        BizException e = RemoteErrors.toBizException(500,
                "{\"code\":99999,\"message\":\"未知错误\"}", objectMapper);

        assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INTERNAL_ERROR);
        assertThat(e.getMessage()).isEqualTo("未知错误");
    }

    @Test
    void usesGenericMessageWhenBodyHasNoMessage() {
        BizException e = RemoteErrors.toBizException(401, "{\"code\":10003}", objectMapper);

        assertThat(e.getErrorCode()).isEqualTo(ErrorCode.UNAUTHORIZED);
        assertThat(e.getMessage()).isEqualTo("内部服务调用失败");
    }
}
