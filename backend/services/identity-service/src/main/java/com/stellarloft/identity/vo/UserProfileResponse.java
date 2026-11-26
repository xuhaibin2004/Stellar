package com.stellarloft.identity.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 公开个人主页响应：不含 email / phone / status 等敏感字段。
 */
@Schema(description = "公开个人主页")
public record UserProfileResponse(

        @Schema(description = "用户 ID（字符串形式）")
        Long id,

        @Schema(description = "用户名")
        String username,

        @Schema(description = "昵称")
        String nickname,

        @Schema(description = "头像相对路径", nullable = true)
        String avatarUrl,

        @Schema(description = "简介", nullable = true)
        String bio,

        @Schema(description = "角色")
        String role,

        @Schema(description = "技术栈标签")
        List<String> techTags,

        @Schema(description = "发帖数")
        Integer postCount,

        @Schema(description = "回答数")
        Integer answerCount,

        @Schema(description = "提问数（问答域轮次新增）")
        Integer questionCount,

        @Schema(description = "获赞数")
        Integer likeReceivedCount,

        @Schema(description = "粉丝数（关注域轮次新增）")
        Integer followerCount,

        @Schema(description = "关注数（关注域轮次新增）")
        Integer followingCount,

        @Schema(description = "当前查看者是否已关注该用户；游客与本人恒 false")
        Boolean followed,

        @Schema(description = "注册时间")
        LocalDateTime createdAt,

        // ===== 激励成长轮次在末尾追加（只增不改） =====

        @Schema(description = "声望值")
        Integer reputation,

        @Schema(description = "声望等级号（1-6），由声望实时计算")
        Integer level,

        @Schema(description = "等级名，如「正式成员」")
        String levelName,

        @Schema(description = "下一级声望门槛；满级为 null（前端显示「已达最高等级」）", nullable = true)
        Integer nextLevelReputation,

        // ===== 私信轮次在末尾追加（只增不改） =====

        @Schema(description = "当前查看者是否已拉黑该用户；游客与本人恒 false；被拉黑方不感知")
        Boolean blocked
) {
}