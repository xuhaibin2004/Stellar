package com.stellarloft.notification.vo;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "立即生成摘要的结果（幂等，始终 200）")
public record GenerateDigestResponse(
        @Schema(description = "本次是否新建了摘要") boolean created,
        @Schema(description = "摘要详情；窗口内没有未读通知时为 null", nullable = true)
        NotificationDigestDetailResponse digest) {
}