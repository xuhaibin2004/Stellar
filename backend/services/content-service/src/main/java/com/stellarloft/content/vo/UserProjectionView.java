package com.stellarloft.content.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

/**
 * 用户投影行（运维对账快照，{@code GET /internal/user-projections/snapshot}）。
 *
 * <p>只读视图：把实体挡在 {@code map} 层以内，避免实体字段（以及未来新增的内部列）
 * 顺着内部接口漏到别的服务。字段与 {@code t_content_user_projection} 一一对应。
 */
@Schema(description = "内容域用户投影行（内部对账用）")
public record UserProjectionView(

        @Schema(description = "用户 ID")
        Long userId,

        @Schema(description = "用户名快照")
        String username,

        @Schema(description = "昵称快照")
        String nickname,

        @Schema(description = "头像相对路径快照")
        String avatarUrl,

        @Schema(description = "角色快照：USER / MODERATOR / ADMIN")
        String role,

        @Schema(description = "状态快照：ACTIVE / DISABLED / BANNED")
        String status,

        @Schema(description = "是否已注销：0 否 / 1 是")
        Integer deleted,

        @Schema(description = "事件版本（毫秒时间戳单调递增，乱序保护用）")
        Long version,

        @Schema(description = "本地写入时间")
        LocalDateTime updatedAt
) {
}
