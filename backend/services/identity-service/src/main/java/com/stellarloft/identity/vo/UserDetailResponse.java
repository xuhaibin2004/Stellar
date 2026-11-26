package com.stellarloft.identity.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 本人完整资料响应：在公开字段基础上增加 email / phone / status。
 */
@Schema(description = "本人完整资料")
public record UserDetailResponse(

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

        @Schema(description = "邮箱", nullable = true)
        String email,

        @Schema(description = "手机号", nullable = true)
        String phone,

        @Schema(description = "状态：ACTIVE / DISABLED / BANNED")
        String status,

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

        @Schema(description = "本人查看自己的资料时恒 false（不关注自己）")
        Boolean followed,

        @Schema(description = "注册时间")
        LocalDateTime createdAt
) {
}