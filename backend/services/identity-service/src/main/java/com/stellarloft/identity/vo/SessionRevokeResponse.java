package com.stellarloft.identity.vo;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "下线指定设备结果")
public record SessionRevokeResponse(
        boolean revoked,
        @Schema(description = "被下线的是当前 X-Device-Id 对应会话时为 true") boolean currentRevoked) {
}