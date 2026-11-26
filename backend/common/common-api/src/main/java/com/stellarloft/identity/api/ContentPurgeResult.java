package com.stellarloft.identity.api;

import java.util.List;

/**
 * content-service 账号清理结果：本地删除计数、需要 identity 回写的跨域修正、待回收附件路径。
 */
public record ContentPurgeResult(
        int posts,
        int questions,
        int answers,
        int comments,
        List<PostInteractionRevocation> postRevocations,
        List<AnswerInteractionRevocation> answerRevocations,
        List<AnswerCountDelta> answerCountDeltas,
        List<ReputationAdjustment> reputationAdjustments,
        List<String> uploadPaths
) {
}
