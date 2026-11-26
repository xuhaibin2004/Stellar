package com.stellarloft.common.api;

/**
 * 统一响应体，与前端 frontend/src/types/api.ts 的 ApiResponse 对齐：
 *
 * <pre>{ "code": 0, "message": "ok", "data": { } }</pre>
 *
 * code=0 表示成功；失败时 HTTP 状态码与业务码同时体现（4xx/5xx）。
 */
public record ApiResponse<T>(int code, String message, T data) {

    public static ApiResponse<Void> ok() {
        return new ApiResponse<>(ErrorCode.SUCCESS.getCode(), ErrorCode.SUCCESS.getMessage(), null);
    }

    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>(ErrorCode.SUCCESS.getCode(), ErrorCode.SUCCESS.getMessage(), data);
    }

    public static ApiResponse<Void> fail(ErrorCode errorCode) {
        return new ApiResponse<>(errorCode.getCode(), errorCode.getMessage(), null);
    }

    public static <T> ApiResponse<T> fail(ErrorCode errorCode, String message) {
        return new ApiResponse<>(errorCode.getCode(), message, null);
    }

    public static <T> ApiResponse<T> fail(int code, String message) {
        return new ApiResponse<>(code, message, null);
    }

    /** 带附加数据（如字段级校验错误）的失败响应 */
    public static <T> ApiResponse<T> fail(int code, String message, T data) {
        return new ApiResponse<>(code, message, data);
    }
}
