package com.stellarloft.governance.dto;

import com.stellarloft.moderation.api.SensitiveWordConstants;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 新建敏感词词条请求。
 *
 * <p>只做<b>形状</b>校验（非空、长度）；归一化后是否为空 / 是否超长、分类与模式是否合法、
 * 归一化是否撞唯一键，都在服务层判定——那些规则需要 {@code SensitiveWordNormalizer}
 * 与数据库，放进注解里会变成第二份真值。
 */
@Schema(description = "新建敏感词词条请求")
public record SensitiveWordCreateRequest(

        @Schema(description = "词条原文（去首尾空白后非空，且归一化后也不超过 64 个字符）")
        @NotBlank(message = "词条不能为空")
        @Size(max = SensitiveWordConstants.MAX_WORD_LENGTH, message = "词条最多 64 个字符")
        String word,

        @Schema(description = "分类：ABUSE / PORNOGRAPHY / ILLEGAL / ADVERTISEMENT / SPAM / OTHER（默认 OTHER）")
        String category,

        @Schema(description = "匹配模式：CONTAINS（默认）/ WHOLE_WORD")
        String matchMode,

        @Schema(description = "是否启用（默认 true；false 表示先入库但不参与拦截）")
        Boolean active,

        @Schema(description = "管理员备注（误杀说明 / 来源工单，≤200）")
        @Size(max = SensitiveWordConstants.MAX_REMARK_LENGTH, message = "备注最多 200 个字符")
        String remark
) {
}
