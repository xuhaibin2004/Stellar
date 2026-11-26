package com.stellarloft.mail.api;

/**
 * 内部接口 I6：按邮箱清除投递抑制记录请求（换绑邮箱确认后由核心服务调用）。
 */
public record ClearSuppressionByEmailRequest(
        String email
) {
}