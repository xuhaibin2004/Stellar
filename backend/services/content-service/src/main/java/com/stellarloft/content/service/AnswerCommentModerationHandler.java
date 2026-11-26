package com.stellarloft.content.service;

import com.stellarloft.moderation.api.ModerationTargetHandler;
import com.stellarloft.moderation.api.ReportTargetType;
import com.stellarloft.content.vo.AnswerCommentRef;
import com.stellarloft.content.service.AnswerCommentService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 回答评论处置与举报快照 SPI 实现（归属 qa.comment）。
 */
@Component
@RequiredArgsConstructor
public class AnswerCommentModerationHandler implements ModerationTargetHandler {

    private final AnswerCommentService answerCommentService;

    @Override
    public String targetType() {
        return ReportTargetType.ANSWER_COMMENT;
    }

    @Override
    public TargetSnapshot snapshot(Long targetId, Long reporterId) {
        AnswerCommentRef ref = answerCommentService.reportRef(targetId);
        return new TargetSnapshot(ref.authorId(), ref.summary(), ref.questionId());
    }

    @Override
    public AdminTargetRef adminRef(Long targetId) {
        AnswerCommentRef ref = answerCommentService.adminRef(targetId);
        return new AdminTargetRef(ref.id(), ref.authorId(), null, null,
                null, null, null,
                new TargetParents(null, ref.questionId(), ref.answerId(), null, ref.id(), null));
    }

    @Override
    public void delete(Long targetId) {
        answerCommentService.moderateDelete(targetId);
    }
}