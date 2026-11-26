package com.stellarloft.identity.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/** 203 强制下线结果：返回真实吊销条数，0 条合法（幂等友好）。 */
@Schema(description = "管理员强制下线结果")
public record AdminForceLogoutResponse(

        @Schema(description = "吊销的刷新令牌条数（0 条合法）")
        int revokedSessions) {
}