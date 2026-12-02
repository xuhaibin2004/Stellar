package com.stellarloft.governance.dto;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.moderation.api.ModerationAction;
import com.stellarloft.moderation.api.ModerationTargetType;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.Locale;
import java.util.Set;

/**
 * 后台操作日志筛选参数（{@code GET /api/admin/logs} 列表与导出共用）。
 *
 * <p>集中校验：非法值一律 400/10001，由静态工厂 {@link #of} 在 Controller 层完成——
 * Service 拿到的查询对象恒为合法形态（targetType 已归一大写、status 缺省 SUCCESS）。
 *
 * <p>校验纪律：日志的 {@code target_type} 已实际写入 REPORT / ANNOUNCEMENT / BOARD / TAG
 * 等非举报目标，校验必须走 {@link ModerationTargetType} 全集，
 * <b>绝不可误用 {@code ReportTargetType.isValid}</b>（会把合法日志拦成 400）。
 */
public record AdminLogQuery(
        String action,
        Long operatorId,
        String targetType,
        Long targetId,
        String status,
        LocalDateTime from,
        LocalDateTime to
) {

    /** status 的「不过滤」哨兵值（导出取证常需要连 FAILED / UNKNOWN 一起看） */
    public static final String STATUS_ALL = "ALL";

    private static final Set<String> ALLOWED_STATUSES = Set.of("PENDING", "SUCCESS", "FAILED", "UNKNOWN");

    public static AdminLogQuery of(String action, Long operatorId, String targetType, Long targetId,
            String status, LocalDateTime from, LocalDateTime to) {
        if (!ModerationAction.isValidFilter(action)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "action 筛选值不合法");
        }
        String effectiveTargetType = StringUtils.hasText(targetType)
                ? targetType.trim().toUpperCase(Locale.ROOT)
                : null;
        if ("ALL".equals(effectiveTargetType)) {
            effectiveTargetType = null;
        }
        if (effectiveTargetType != null && !ModerationTargetType.isValid(effectiveTargetType)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "targetType 筛选值不合法");
        }
        if (targetId != null && effectiveTargetType == null) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "按目标 ID 筛选须同时指定 targetType");
        }
        String effectiveStatus;
        if (!StringUtils.hasText(status)) {
            // 既有视图语义：默认只看 SUCCESS，保持向后兼容
            effectiveStatus = "SUCCESS";
        } else {
            effectiveStatus = status.trim().toUpperCase(Locale.ROOT);
            if (!STATUS_ALL.equals(effectiveStatus) && !ALLOWED_STATUSES.contains(effectiveStatus)) {
                throw new BizException(ErrorCode.VALIDATION_FAILED, "status 筛选值不合法");
            }
        }
        if (from != null && to != null && from.isAfter(to)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "from 不能晚于 to");
        }
        return new AdminLogQuery(action, operatorId, effectiveTargetType, targetId, effectiveStatus, from, to);
    }
}
