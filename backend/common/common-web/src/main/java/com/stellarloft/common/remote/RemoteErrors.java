package com.stellarloft.common.remote;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 把「远端服务的错误响应」还原成本地 {@link BizException}。
 *
 * <p>各服务的 {@code GlobalExceptionHandler} 用 {@code ApiResponse.fail(code, message)} + 对应
 * HTTP 状态码回包，Feign 在非 2xx 时只给出状态码与原始 body；这里按 body 里的业务 code
 * 还原错误码，避免「下游 404 到了上游变成 500」。
 *
 * <p>刻意不依赖任何 Feign 类型，只吃 {@code (status, body)}，这样 common-web 不必引入 feign-core。
 */
public final class RemoteErrors {

    private static final Logger log = LoggerFactory.getLogger(RemoteErrors.class);

    private RemoteErrors() {
    }

    /**
     * @param httpStatus 远端返回的 HTTP 状态码
     * @param body       远端响应体（可能是 {@code {"code":20004,"message":"...","data":null}}）
     * @param mapper     用于解析 body 的 ObjectMapper
     */
    public static BizException toBizException(int httpStatus, String body, ObjectMapper mapper) {
        if (body != null && !body.isBlank()) {
            try {
                JsonNode node = mapper.readTree(body);
                JsonNode codeNode = node.get("code");
                if (codeNode != null && codeNode.canConvertToInt()) {
                    ErrorCode errorCode = ErrorCode.of(codeNode.asInt());
                    JsonNode messageNode = node.get("message");
                    String message = messageNode != null && !messageNode.isNull() && !messageNode.asText().isBlank()
                            ? messageNode.asText()
                            : "内部服务调用失败";
                    return new BizException(errorCode, message);
                }
            } catch (Exception e) {
                log.debug("内部服务错误响应解析失败: status={}, err={}", httpStatus, e.getMessage());
            }
        }
        return new BizException(ErrorCode.INTERNAL_ERROR, "内部服务调用失败: HTTP " + httpStatus);
    }
}
