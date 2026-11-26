package com.stellarloft.common.api;

/**
 * 业务异常：携带 ErrorCode，由 common-web 的 GlobalExceptionHandler 统一转换为 ApiResponse。
 * 允许用自定义 message 覆盖错误码默认文案（如参数校验的具体原因）。
 *
 * <p>不依赖 Lombok：common-api 是零框架依赖的契约模块，手写 getter 保持最小依赖面。
 */
public class BizException extends RuntimeException {

    private final ErrorCode errorCode;

    public BizException(ErrorCode errorCode) {
        super(errorCode.getMessage());
        this.errorCode = errorCode;
    }

    public BizException(ErrorCode errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public ErrorCode getErrorCode() {
        return errorCode;
    }
}
