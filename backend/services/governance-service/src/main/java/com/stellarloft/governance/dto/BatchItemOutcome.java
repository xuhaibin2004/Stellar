package com.stellarloft.governance.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 批量操作逐项结果：批量审核 / 批量处置共用。
 * success=false 时携带业务码与文案；convergedByReportId 仅在 CONVERGED 时非空。
 */
@Schema(description = "批量操作逐项结果")
public record BatchItemOutcome(String targetType, Long targetId, boolean success, String outcome,
                               Integer errorCode, String message, Long convergedByReportId) {

    public static final String OUTCOME_RESOLVED = "RESOLVED";
    public static final String OUTCOME_CONVERGED = "CONVERGED";
    public static final String OUTCOME_CONFLICT = "CONFLICT";
    public static final String OUTCOME_FAILED = "FAILED";

    public static BatchItemOutcome resolved(String targetType, Long targetId) {
        return new BatchItemOutcome(targetType, targetId, true, OUTCOME_RESOLVED, null, null, null);
    }

    /** 批内被前序工单的自动收敛覆盖：成功、不报错、不重复审计与通知 */
    public static BatchItemOutcome converged(String targetType, Long targetId, Long convergedByReportId) {
        return new BatchItemOutcome(targetType, targetId, true, OUTCOME_CONVERGED, null, null, convergedByReportId);
    }

    /** 被批外并发管理员抢先处理 */
    public static BatchItemOutcome conflict(String targetType, Long targetId, int errorCode, String message) {
        return new BatchItemOutcome(targetType, targetId, false, OUTCOME_CONFLICT, errorCode, message, null);
    }

    public static BatchItemOutcome failed(String targetType, Long targetId, int errorCode, String message) {
        return new BatchItemOutcome(targetType, targetId, false, OUTCOME_FAILED, errorCode, message, null);
    }
}
