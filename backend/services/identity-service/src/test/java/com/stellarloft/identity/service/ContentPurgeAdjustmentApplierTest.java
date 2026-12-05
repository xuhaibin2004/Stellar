package com.stellarloft.identity.service;

import com.stellarloft.identity.api.AnswerCountDelta;
import com.stellarloft.identity.api.AnswerInteractionRevocation;
import com.stellarloft.identity.api.ContentPurgeResult;
import com.stellarloft.identity.api.PostInteractionRevocation;
import com.stellarloft.identity.api.ReputationAction;
import com.stellarloft.identity.api.ReputationAdjustment;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class ContentPurgeAdjustmentApplierTest {

    private final UserService userService = mock(UserService.class);
    private final ContentPurgeAdjustmentApplier applier = new ContentPurgeAdjustmentApplier(userService);

    @Test
    void appliesAllAdjustmentKinds() {
        ContentPurgeResult result = new ContentPurgeResult(1, 1, 1, 1,
                List.of(new PostInteractionRevocation(99L, 40L, 2, 1)),
                List.of(new AnswerInteractionRevocation(77L, 60L, 3)),
                List.of(new AnswerCountDelta(99L, -1)),
                List.of(new ReputationAdjustment(88L, "QUESTION_ANSWER_RETRACTED", "ANSWER", 30L)),
                List.of(),
                List.of(new AnswerCountDelta(77L, -1)));

        applier.apply(result);

        verify(userService).adjustLikeReceivedCount(99L, -2);
        verify(userService).revokePostInteractions(99L, 40L, 2, 1);
        verify(userService).revokeAnswerInteractions(77L, 60L, 3);
        verify(userService).adjustAnswerCount(99L, -1);
        // 采纳榜解耦：已采纳回答随问题级联删除时，作者被采纳数单独回写
        verify(userService).adjustAcceptedAnswerCount(77L, -1);
        verify(userService).adjustReputation(
                88L, ReputationAction.QUESTION_ANSWER_RETRACTED, "ANSWER", 30L);
    }
}
