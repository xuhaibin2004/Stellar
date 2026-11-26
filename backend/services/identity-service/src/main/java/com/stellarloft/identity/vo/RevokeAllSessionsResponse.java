package com.stellarloft.identity.vo;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "下线其他设备结果")
public record RevokeAllSessionsResponse(int revokedCount) {
}