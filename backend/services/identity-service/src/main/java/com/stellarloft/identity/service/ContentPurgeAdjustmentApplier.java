package com.stellarloft.identity.service;

import com.stellarloft.identity.api.AnswerCountDelta;
import com.stellarloft.identity.api.AnswerInteractionRevocation;
import com.stellarloft.identity.api.ContentPurgeResult;
import com.stellarloft.identity.api.PostInteractionRevocation;
import com.stellarloft.identity.api.ReputationAction;
import com.stellarloft.identity.api.ReputationAdjustment;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.HashSet;
import java.util.Set;

/** 把 content-service 返回的跨域修正写回 identity 的计数与声望账本。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ContentPurgeAdjustmentApplier {

    private final UserService userService;

    public void apply(ContentPurgeResult result) {
        if (result == null) {
            return;
        }
        if (result.postRevocations() != null) {
            Set<Long> seenPosts = new HashSet<>();
            for (PostInteractionRevocation row : result.postRevocations()) {
                if (row.authorId() == null || row.postId() == null
                        || row.likeCount() + row.favoriteCount() <= 0
                        || !seenPosts.add(row.postId())) {
                    continue;
                }
                if (row.likeCount() > 0) {
                    userService.adjustLikeReceivedCount(row.authorId(), -row.likeCount());
                }
                if (row.likeCount() + row.favoriteCount() > 0) {
                    userService.revokePostInteractions(
                            row.authorId(), row.postId(), row.likeCount(), row.favoriteCount());
                }
            }
        }
        if (result.answerRevocations() != null) {
            Set<Long> seenAnswers = new HashSet<>();
            for (AnswerInteractionRevocation row : result.answerRevocations()) {
                if (row.authorId() != null && row.answerId() != null
                        && row.upvoteCount() > 0 && seenAnswers.add(row.answerId())) {
                    userService.revokeAnswerInteractions(
                            row.authorId(), row.answerId(), row.upvoteCount());
                }
            }
        }
        if (result.answerCountDeltas() != null) {
            for (AnswerCountDelta row : result.answerCountDeltas()) {
                if (row.userId() != null && row.delta() != 0) {
                    userService.adjustAnswerCount(row.userId(), row.delta());
                }
            }
        }
        if (result.acceptedAnswerCountDeltas() != null) {
            for (AnswerCountDelta row : result.acceptedAnswerCountDeltas()) {
                if (row.userId() != null && row.delta() != 0) {
                    userService.adjustAcceptedAnswerCount(row.userId(), row.delta());
                }
            }
        }
        if (result.reputationAdjustments() != null) {
            Set<String> seen = new HashSet<>();
            for (ReputationAdjustment row : result.reputationAdjustments()) {
                if (row.userId() == null) {
                    continue;
                }
                String key = row.userId() + "|" + row.action() + "|" + row.targetType() + "|" + row.targetId();
                if (!seen.add(key)) {
                    continue;
                }
                try {
                    userService.adjustReputation(row.userId(), ReputationAction.valueOf(row.action()),
                            row.targetType(), row.targetId());
                } catch (IllegalArgumentException e) {
                    log.warn("忽略未知声望动作: action={}, userId={}", row.action(), row.userId());
                }
            }
        }
    }
}
