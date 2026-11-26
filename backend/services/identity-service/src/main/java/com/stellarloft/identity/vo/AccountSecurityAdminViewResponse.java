package com.stellarloft.identity.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

/**
 * 200 管理员安全视图（只读）：管理员决策所需最小集。
 * 不含 email / phone（口径同 statistics：管理端点零 PII 扩散）。
 */
@Schema(description = "管理员账号安全视图")
public record AccountSecurityAdminViewResponse(

        @Schema(description = "目标用户 ID")
        Long userId,

        @Schema(description = "两步验证是否已启用")
        boolean totpEnabled,

        @Schema(description = "是否被管理员强制两步验证")
        boolean totpRequired,

        @Schema(description = "两步验证启用时间；未启用为 null", nullable = true)
        LocalDateTime totpEnabledAt,

        @Schema(description = "剩余未使用恢复码数量（未启用为 0）")
        int unusedRecoveryCodes,

        @Schema(description = "活跃会话数（revoked_at IS NULL 且 expires_at > now）")
        int activeSessions,

        @Schema(description = "邮箱是否已验证")
        boolean emailVerified,

        @Schema(description = "账号状态：ACTIVE / DISABLED / BANNED", example = "ACTIVE")
        String status) {
}