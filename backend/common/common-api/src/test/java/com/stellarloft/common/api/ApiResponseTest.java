package com.stellarloft.common.api;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ApiResponseTest {

    @Test
    @DisplayName("成功响应 code=0，message=ok")
    void okResponse() {
        ApiResponse<String> resp = ApiResponse.ok("data");
        assertThat(resp.code()).isZero();
        assertThat(resp.message()).isEqualTo("ok");
        assertThat(resp.data()).isEqualTo("data");
    }

    @Test
    @DisplayName("失败响应携带错误码与自定义文案")
    void failResponse() {
        ApiResponse<Void> resp = ApiResponse.fail(ErrorCode.USERNAME_EXISTS);
        assertThat(resp.code()).isEqualTo(20001);
        assertThat(resp.message()).isEqualTo("用户名已存在");

        ApiResponse<Void> custom = ApiResponse.fail(ErrorCode.VALIDATION_FAILED, "用户名格式不正确");
        assertThat(custom.code()).isEqualTo(10001);
        assertThat(custom.message()).isEqualTo("用户名格式不正确");
    }
}
