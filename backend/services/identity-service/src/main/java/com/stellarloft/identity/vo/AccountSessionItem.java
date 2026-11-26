package com.stellarloft.identity.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;
import com.stellarloft.identity.entity.User;

/** 154 登录设备列表项：不含 token_hash / 完整 IP / device_id。 */
@Schema(description = "登录设备项")
public record AccountSessionItem(
        Long id,
        @Schema(description = "「Chrome · Windows」短标签") String deviceLabel,
        @Schema(description = "User-Agent（≤120 字符）", nullable = true) String userAgent,
        @Schema(description = "脱敏 IP：IPv4 前三段 / IPv6 前四组", nullable = true) String ipMasked,
        LocalDateTime createdAt,
        @Schema(description = "最近使用时间；V15 前的存量行为 null", nullable = true) LocalDateTime lastUsedAt,
        LocalDateTime expiresAt,
        boolean current) {
}
