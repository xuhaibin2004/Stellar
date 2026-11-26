package com.stellarloft.common;

import com.stellarloft.common.api.ErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** 10008 错误码门禁：被强制用户自行关闭 2FA 的专用可编程判别码（唯一新增）。 */
class ErrorCode10008Test {

    @Test
    @DisplayName("10008 存在且编码正确")
    void codeIs10008() {
        assertThat(ErrorCode.TWO_FACTOR_ENFORCED.getCode()).isEqualTo(10008);
    }

    @Test
    @DisplayName("HTTP 状态 409 CONFLICT")
    void httpStatusConflict() {
        assertThat(ErrorCode.TWO_FACTOR_ENFORCED.getHttpStatus()).isEqualTo(409);
    }

    @Test
    @DisplayName("文案说明强制语义与不可自行关闭")
    void messageDescribesEnforcement() {
        assertThat(ErrorCode.TWO_FACTOR_ENFORCED.getMessage())
                .contains("强制两步验证")
                .contains("不能自行关闭");
    }

    @Test
    @DisplayName("枚举序紧跟 10007（TWO_FACTOR_INVALID）之后，仍在 2xxxx 段之前")
    void declaredRightAfter10007() {
        ErrorCode[] values = ErrorCode.values();
        int invalid = -1;
        int enforced = -1;
        int usernameExists = -1;
        for (int i = 0; i < values.length; i++) {
            if (values[i] == ErrorCode.TWO_FACTOR_INVALID) {
                invalid = i;
            }
            if (values[i] == ErrorCode.TWO_FACTOR_ENFORCED) {
                enforced = i;
            }
            if (values[i] == ErrorCode.USERNAME_EXISTS) {
                usernameExists = i;
            }
        }
        assertThat(enforced).isEqualTo(invalid + 1);
        assertThat(enforced).isLessThan(usernameExists);
    }
}
