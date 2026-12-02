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
    void restoresForbiddenBusinessErrorAsIs() {
        BizException e = RemoteErrors.toBizException(403,
                "{\"code\":10004,\"message\":\"无权限\"}", objectMapper);

        assertThat(e.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN);
        assertThat(e.getMessage()).isEqualTo("无权限");
    }

    @Test
    void restoresValidationBusinessErrorAsIs() {
        BizException e = RemoteErrors.toBizException(400,
                "{\"code\":10001,\"message\":\"参数校验失败\"}", objectMapper);

        assertThat(e.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(e.getMessage()).isEqualTo("参数校验失败");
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
    void successCodeOnFailedResponseNeverBecomesSuccess() {
        // 非 2xx 却回 code=0：绝不能还原成 SUCCESS（否则上游把失败当成功继续走）
        BizException e = RemoteErrors.toBizException(500,
                "{\"code\":0,\"message\":\"ok\"}", objectMapper);

        assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INTERNAL_ERROR);
        assertThat(e.getErrorCode()).isNotEqualTo(ErrorCode.SUCCESS);
        assertThat(e.getErrorCode().getHttpStatus()).isEqualTo(500);
    }

    @Test
    void internalTokenMismatchIsNotPropagatedAsUnauthorized() {
        // 内部令牌不一致 → 401/10003；不能透传给前端，否则正常登录用户会被踢登出
        BizException e = RemoteErrors.toBizException(401,
                "{\"code\":10003,\"message\":\"内部令牌无效\"}", objectMapper);

        assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INTERNAL_ERROR);
        assertThat(e.getErrorCode()).isNotEqualTo(ErrorCode.UNAUTHORIZED);
        assertThat(e.getErrorCode().getHttpStatus()).isEqualTo(500);
    }

    @Test
    void unauthorizedCodeOnAnyStatusIsTreatedAsInternalFailure() {
        // 部分容器/代理会把内部 401 改写成 403 或 500，业务码仍是 10003
        BizException e = RemoteErrors.toBizException(403,
                "{\"code\":10003,\"message\":\"登录态无效或已过期\"}", objectMapper);

        assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INTERNAL_ERROR);
    }

    @Test
    void usesGenericMessageWhenBodyHasNoMessage() {
        BizException e = RemoteErrors.toBizException(502, "{\"code\":50000}", objectMapper);

        assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INTERNAL_ERROR);
        assertThat(e.getMessage()).isEqualTo("内部服务调用失败");
    }
}
