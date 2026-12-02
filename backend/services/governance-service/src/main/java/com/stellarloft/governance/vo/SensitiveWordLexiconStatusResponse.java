package com.stellarloft.governance.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

/**
 * 词库状态巡检（{@code GET /api/admin/sensitive-words/status} 与 {@code /reload} 共用）。
 *
 * <p>把「数据库真相」与「本机内核」并排放出来，是为了让管理员一眼看出**是否已经收敛**：
 * {@code dbVersion} 是库里的版本号，{@code localMatcherVersion} 是本进程自动机里的版本号。
 * 两者不等表示本机还没追平（等待广播 / 对账），此时试词结果反映的是旧词库。
 *
 * <p>{@code redisSyncEnabled} 取的是「发布器实际装配成了 Redis 实现吗」，而不是某个配置开关的
 * 字面值——配置写着 {@code true} 但发布器因为类缺失降级成 Noop 的情况也必须如实反映。
 */
@Schema(description = "词库状态巡检")
public record SensitiveWordLexiconStatusResponse(

        @Schema(description = "数据库当前词库版本号（t_sensitive_word_meta.version；元数据缺行时为 0）")
        long dbVersion,

        @Schema(description = "本机内核当前动态版本号")
        long localMatcherVersion,

        @Schema(description = "启用词条数")
        int activeCount,

        @Schema(description = "停用词条数")
        int inactiveCount,

        @Schema(description = "静态基线（环境变量）词条数")
        int staticBaselineCount,

        @Schema(description = "当前生效词条总数（静态 ∪ 动态）")
        int effectiveCount,

        @Schema(description = "Redis 广播通道是否真的生效（发布器为 Redis 实现）")
        boolean redisSyncEnabled,

        @Schema(description = "词库最近变更时间", nullable = true)
        LocalDateTime lastUpdatedAt
) {
}
