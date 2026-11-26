package com.stellarloft.identity.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import com.stellarloft.identity.domain.service.Base32;

/** 150 生成待启用种子：secret / otpauthUri 只返回这一次。 */
@Schema(description = "两步验证待启用种子")
public record TwoFactorSetupResponse(
        @Schema(description = "Base32 密钥（32 字符）") String secret,
        @Schema(description = "otpauth:// URI，可手动添加到验证器") String otpauthUri,
        @Schema(description = "签发方", example = "StellarLoft") String issuer,
        @Schema(description = "账号名") String account,
        @Schema(description = "验证码位数") int digits,
        @Schema(description = "步长（秒）") int period,
        @Schema(description = "算法", example = "SHA1") String algorithm) {
}
