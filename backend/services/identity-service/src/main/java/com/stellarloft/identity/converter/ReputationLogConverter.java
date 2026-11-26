package com.stellarloft.identity.converter;

import com.stellarloft.identity.api.ReputationAction;
import com.stellarloft.identity.api.ReputationLogItem;
import com.stellarloft.identity.entity.ReputationLog;

/** ReputationLog 的 Entity → VO 转换。 */
public final class ReputationLogConverter {

    private ReputationLogConverter() {
    }

    public static ReputationLogItem toItem(ReputationLog row) {
        return new ReputationLogItem(row.getId(), row.getAction(),
                ReputationAction.labelOf(row.getAction()), row.getDelta(),
                row.getTargetType(), row.getTargetId(), row.getCreatedAt());
    }
}
