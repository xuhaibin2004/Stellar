package com.stellarloft.identity.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 140 账号安全状态：email 完整（本人可见），pendingEmail 脱敏；
 * 两步验证轮次追加 4 字段；第三方 OAuth 轮次追加 hasPassword 与 oauthBindings（只增不改）。
 */
@Schema(description = "账号安全状态")
public record AccountSecurityResponse(
        @Schema(description = "当前邮箱（完整，本人可见）；无邮箱为 null", nullable = true)
        String email,
        @Schema(description = "邮箱是否已验证；无邮箱恒 false")
        boolean emailVerified,
        @Schema(description = "验证时间；未验证为 null", nullable = true)
        LocalDateTime emailVerifiedAt,
        @Schema(description = "待确认换绑的新邮箱（脱敏）；无待确认换绑为 null", nullable = true)
        String pendingEmail,
        @Schema(description = "待确认换绑令牌的过期时间", nullable = true)
        LocalDateTime pendingEmailExpiresAt,
        @Schema(description = "两步验证是否已启用")
        boolean twoFactorEnabled,
        @Schema(description = "两步验证启用时间；未启用为 null", nullable = true)
        LocalDateTime twoFactorEnabledAt,
        @Schema(description = "已生成待启用种子但未确认启用")
        boolean twoFactorPending,
        @Schema(description = "剩余未使用恢复码数量；未启用为 0")
        int recoveryCodesRemaining,
        @Schema(description = "当前账号是否已设置本地登录密码（OAuth 自动注册用户设置前为 false）")
        boolean hasPassword,
        @Schema(description = "已绑定的第三方 OAuth 账号列表")
        List<OAuthBindingItem> oauthBindings) {
}