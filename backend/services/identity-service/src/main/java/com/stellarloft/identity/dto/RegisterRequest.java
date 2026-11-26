package com.stellarloft.identity.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.util.StringUtils;

/**
 * 注册请求：用户名 + 密码 + 邮箱 + 6 位邮箱验证码。
 *
 * <p>本轮口径变更：
 * <ul>
 *   <li><b>手机号注册已暂时关闭</b>：{@code phone} 字段保留只为给出明确错误，
 *       提交非空值会被服务端拒绝（{@code stellar.registration.phone-enabled} 可恢复）；</li>
 *   <li><b>邮箱必须先收验证码</b>：{@code emailCode} 由 {@code POST /api/auth/register/email-code}
 *       下发，注册时校验通过才建号；</li>
 *   <li>跨字段规则（至少一个联系方式）仍由 {@link #isContactProvided()} 表达，
 *       这样在验证码开关被关闭（回滚）时旧行为依旧成立。</li>
 * </ul>
 */
@Schema(description = "注册请求")
public record RegisterRequest(

        @Schema(description = "用户名，3-20 位字母/数字/下划线，不区分大小写", example = "stellar_dev")
        @NotBlank(message = "用户名不能为空")
        @Pattern(regexp = "^[a-zA-Z0-9_]{3,20}$", message = "用户名须为 3-20 位字母、数字或下划线")
        String username,

        @Schema(description = "邮箱（当前唯一受支持的注册方式）", example = "dev@example.com", nullable = true)
        @Email(message = "邮箱格式不正确")
        @Size(max = 128, message = "邮箱不能超过 128 个字符")
        String email,

        @Schema(description = "手机号；手机号注册已暂时关闭，请勿提交", example = "13800138000", nullable = true)
        @Pattern(regexp = "^\\d{11}$", message = "手机号须为 11 位数字")
        String phone,

        @Schema(description = "邮箱验证码，6 位数字（先调 /api/auth/register/email-code 获取）",
                example = "123456", nullable = true)
        @Pattern(regexp = "^\\d{6}$", message = "验证码须为 6 位数字")
        String emailCode,

        @Schema(description = "密码，8-32 位且同时包含字母与数字")
        @NotBlank(message = "密码不能为空")
        @Size(min = 8, max = 32, message = "密码须为 8-32 位")
        @Pattern(regexp = "^(?=.*[A-Za-z])(?=.*\\d).+$", message = "密码须同时包含字母与数字")
        String password
) {

    /**
     * email/phone 至少一个非空（应用层校验，数据库不强制，理由见 V1 迁移脚本注释）。
     *
     * <p>验证码开关打开时，服务端还会额外要求 email 与 emailCode 都非空；
     * 这里只保留「至少一个联系方式」这一条与开关无关的规则。
     */
    @AssertTrue(message = "邮箱与手机号至少填写一个")
    public boolean isContactProvided() {
        return StringUtils.hasText(email) || StringUtils.hasText(phone);
    }
}
