package com.stellarloft.governance.converter;

import com.stellarloft.governance.vo.AdminReportItem;
import com.stellarloft.governance.vo.ModerationResultResponse;
import com.stellarloft.governance.vo.ReviewQueueItem;

import java.time.LocalDateTime;

/** 审核队列 / 处置结果的 VO 组装。 */
public final class ReviewConverter {

    private ReviewConverter() {
    }

    public static ReviewQueueItem toQueueItem(String targetType, Long targetId, String title, String excerpt,
                                              AdminReportItem.TargetAuthor author, LocalDateTime createdAt) {
        return new ReviewQueueItem(targetType, targetId, title, excerpt, author, createdAt);
    }

    public static ModerationResultResponse toModerationResult(String targetType, Long targetId, String status,
                                                              Boolean pinned, Boolean featured, Boolean locked) {
        return new ModerationResultResponse(targetType, targetId, status, pinned, featured, locked);
    }
}
