package com.stellarloft.identity.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * 排行榜响应：总榜（不衰减、无周榜/月榜），不做分页（只取前 N）。
 */
@Schema(description = "排行榜")
public record LeaderboardResponse(

        @Schema(description = "榜单类型：reputation / posts / answers / accepted")
        String type,

        @Schema(description = "前 N 名（按 value 降序，同值按 userId 升序稳定排序）")
        List<LeaderboardItem> items
) {
}