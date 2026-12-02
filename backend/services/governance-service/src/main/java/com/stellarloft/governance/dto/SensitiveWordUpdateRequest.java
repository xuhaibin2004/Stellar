package com.stellarloft.governance.dto;

import com.stellarloft.moderation.api.SensitiveWordConstants;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 编辑敏感词词条请求（覆盖词面 / 分类 / 匹配模式 / 备注）。
 *
 * <p><b>三个可空字段的语义统一为「{@code null} = 未提供，保持原值」</b>：
 * <ul>
 *   <li>{@code category} / {@code matchMode}：省略它们不该把分类悄悄重置成 {@code OTHER}、
 *       把 {@code WHOLE_WORD} 悄悄放宽成 {@code CONTAINS}（后者等于开了一条绕过路径）；</li>
 *   <li>{@code remark}：同理，省略即保持；想清空备注请显式传空串 {@code ""}。</li>
 * </ul>
 *
 * <p><b>启用状态不在本请求里</b>：启停走独立的 {@code /activate} 与 {@code /deactivate}
 * 端点，这样「改词」与「上线/下线」在审计上是两条独立动作，不会被一次 PUT 混在一起。
 */
@Schema(description = "编辑敏感词词条请求")
public record SensitiveWordUpdateRequest(

        @Schema(description = "词条原文（必填；归一化后撞其它行 → 409）")
        @NotBlank(message = "词条不能为空")
        @Size(max = SensitiveWordConstants.MAX_WORD_LENGTH, message = "词条最多 64 个字符")
        String word,

        @Schema(description = "分类（null = 保持原值）")
        String category,

        @Schema(description = "匹配模式（null = 保持原值）")
        String matchMode,

        @Schema(description = "备注（null = 保持原值；空串 = 清空）")
        @Size(max = SensitiveWordConstants.MAX_REMARK_LENGTH, message = "备注最多 200 个字符")
        String remark
) {
}
