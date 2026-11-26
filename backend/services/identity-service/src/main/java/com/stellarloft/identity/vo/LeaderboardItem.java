package com.stellarloft.identity.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 排行榜项。隐私：不返回 username / email / phone / bio；
 * value 是该榜的指标值（声望榜为声望、发帖榜为发帖数……），全部为 JSON 数字。
 */
@Schema(description = "排行榜项")
public record LeaderboardItem(

        @Schema(description = "名次，从 1 连续")
        Integer rank,

        @Schema(description = "用户 ID（字符串形式）")
        Long userId,

        @Schema(description = "昵称")
        String nickname,

        @Schema(description = "头像相对路径", nullable = true)
        String avatarUrl,

        @Schema(description = "角色")
        String role,

        @Schema(description = "声望等级号（1-6）")
        Integer level,

        @Schema(description = "等级名，如「正式成员」")
        String levelName,

        @Schema(description = "该榜指标值")
        Integer value
) {
}