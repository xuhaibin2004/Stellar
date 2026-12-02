package com.stellarloft.governance.converter;

import com.stellarloft.governance.entity.ModerationLog;
import com.stellarloft.governance.vo.AdminLogItem;
import com.stellarloft.governance.vo.AdminReportItem;
import com.stellarloft.identity.api.UserBrief;
import com.stellarloft.moderation.api.SystemOperator;

/** ModerationLog 的 Entity ↔ VO 转换。 */
public final class ModerationLogConverter {

    private ModerationLogConverter() {
    }

    public static AdminLogItem toAdminItem(ModerationLog row, UserBrief operator) {
        return new AdminLogItem(row.getId(), toOperatorSummary(row.getOperatorId(), operator),
                row.getAction(), row.getTargetType(), row.getTargetId(), row.getDetail(), row.getCreatedAt(),
                row.getStatus() == null ? "SUCCESS" : row.getStatus(), row.getError());
    }

    /**
     * 操作人摘要。
     *
     * <p>系统操作人（{@link SystemOperator#ID}）不是真实用户，反查必定落空；如果走
     * {@link ReportConverter#toSummary} 会得到 {@code UserSummary(0, null, null)}，
     * 前端就会显示成空白操作人。这里直接给固定昵称「系统自动」。
     */
    private static AdminReportItem.UserSummary toOperatorSummary(Long operatorId, UserBrief operator) {
        if (SystemOperator.isSystem(operatorId)) {
            return new AdminReportItem.UserSummary(operatorId, SystemOperator.DISPLAY_NAME, null);
        }
        return ReportConverter.toSummary(operator, operatorId);
    }
}
