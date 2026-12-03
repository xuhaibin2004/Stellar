package com.stellarloft.content.service;

import com.stellarloft.content.map.ContentOwnershipMapper;
import com.stellarloft.content.map.ContentOwnershipRow;
import com.stellarloft.moderation.api.ModerationTargetHandler;
import com.stellarloft.moderation.api.ReportTargetType;
import com.stellarloft.content.vo.QuestionCommentRef;
import com.stellarloft.content.service.QuestionCommentService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 问题评论处置与举报快照 SPI 实现（归属 qa.comment）。
 */
@Component
@RequiredArgsConstructor
public class QuestionCommentModerationHandler implements ModerationTargetHandler {

    private final QuestionCommentService questionCommentService;
    private final ContentOwnershipMapper ownershipMapper;

    @Override
    public String targetType() {
        return ReportTargetType.QUESTION_COMMENT;
    }

    @Override
    public TargetSnapshot snapshot(Long targetId, Long reporterId) {
        QuestionCommentRef ref = questionCommentService.reportRef(targetId);
        return new TargetSnapshot(ref.authorId(), ref.summary(), ref.questionId());
    }

    @Override
    public AdminTargetRef adminRef(Long targetId) {
        QuestionCommentRef ref = questionCommentService.adminRef(targetId);
        return new AdminTargetRef(ref.id(), ref.authorId(), null, null,
                null, null, null,
                new TargetParents(null, ref.questionId(), null, null, null, ref.id()));
    }

    @Override
    public TargetOwnership ownership(Long targetId) {
        ContentOwnershipRow row = ownershipMapper.selectQuestionCommentOwnership(targetId);
        return row == null ? null
                : new TargetOwnership(targetId, row.getAuthorId(), Boolean.TRUE.equals(row.getDeleted()));
    }

    @Override
    public void delete(Long targetId) {
        questionCommentService.moderateDelete(targetId);
    }
}