package com.stellarloft.content.service;

import com.stellarloft.common.api.PageResult;
import com.stellarloft.content.map.ContentOwnershipMapper;
import com.stellarloft.content.map.ContentOwnershipRow;
import com.stellarloft.content.vo.PostAuthorResponse;
import com.stellarloft.moderation.api.ModerationTargetHandler;
import com.stellarloft.moderation.api.ReportTargetType;
import com.stellarloft.content.vo.AnswerRef;
import com.stellarloft.content.vo.AnswerReviewItem;
import com.stellarloft.content.service.AnswerService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 回答处置与举报快照 SPI 实现（归属 qa）。仅支持 HIDE 标志位，其余标志抛不支持。
 */
@Component
@RequiredArgsConstructor
public class AnswerModerationHandler implements ModerationTargetHandler {

    private final AnswerService answerService;
    private final ContentOwnershipMapper ownershipMapper;

    @Override
    public String targetType() {
        return ReportTargetType.ANSWER;
    }

    @Override
    public TargetSnapshot snapshot(Long targetId, Long reporterId) {
        AnswerRef ref = answerService.reportRef(targetId);
        return new TargetSnapshot(ref.authorId(), ref.summary(), ref.questionId());
    }

    @Override
    public AdminTargetRef adminRef(Long targetId) {
        AnswerRef ref = answerService.adminRef(targetId);
        // 回答处置 / 审核通知均不携带 title，保持与改造前行为完全一致
        return new AdminTargetRef(ref.id(), ref.authorId(), null, ref.status(),
                null, null, null,
                new TargetParents(null, ref.questionId(), ref.id(), null, null, null));
    }

    @Override
    public TargetOwnership ownership(Long targetId) {
        ContentOwnershipRow row = ownershipMapper.selectAnswerOwnership(targetId);
        return row == null ? null
                : new TargetOwnership(targetId, row.getAuthorId(), Boolean.TRUE.equals(row.getDeleted()));
    }

    @Override
    public AdminTargetRef applyFlag(Long targetId, Flag flag, boolean value) {
        if (flag == Flag.HIDE) {
            answerService.setHidden(targetId, value);
            return adminRef(targetId);
        }
        throw unsupported();
    }

    @Override
    public void delete(Long targetId) {
        answerService.moderateDelete(targetId);
    }

    @Override
    public ModerationQueuePage reviewPage(int page, int pageSize) {
        PageResult<AnswerReviewItem> result = answerService.reviewPage(page, pageSize);
        List<ModerationQueueItem> items = result.list().stream().map(AnswerModerationHandler::toQueueItem).toList();
        return new ModerationQueuePage(items, result.total(), result.page(), result.pageSize());
    }

    @Override
    public int countPendingReview() {
        return answerService.countPendingReview();
    }

    @Override
    public AdminTargetRef approve(Long targetId) {
        answerService.approveReview(targetId);
        return adminRef(targetId);
    }

    @Override
    public AdminTargetRef reject(Long targetId, String note) {
        answerService.rejectReview(targetId, note);
        return adminRef(targetId);
    }

    @Override
    public AdminTargetRef approveRejected(Long targetId) {
        // 申诉通过后恢复发布：仅接受 REJECTED -> PUBLISHED，幂等语义见 AnswerService#approveRejectedFromAppeal
        answerService.approveRejectedFromAppeal(targetId);
        return adminRef(targetId);
    }

    private static ModerationQueueItem toQueueItem(AnswerReviewItem item) {
        PostAuthorResponse a = item.author();
        AuthorRef author = a == null
                ? new AuthorRef(null, null, null, null)
                : new AuthorRef(a.id(), a.nickname(), a.avatarUrl(), a.role());
        return new ModerationQueueItem(ReportTargetType.ANSWER, item.id(), item.questionTitle(), item.excerpt(),
                author, item.createdAt());
    }
}
