package com.stellarloft.content.service;

import com.stellarloft.common.api.PageResult;
import com.stellarloft.content.map.ContentOwnershipMapper;
import com.stellarloft.content.map.ContentOwnershipRow;
import com.stellarloft.moderation.api.ModerationTargetHandler;
import com.stellarloft.moderation.api.ReportTargetType;
import com.stellarloft.content.vo.QuestionAdminRef;
import com.stellarloft.content.vo.QuestionRef;
import com.stellarloft.content.vo.QuestionReviewItem;
import com.stellarloft.content.service.QuestionService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 问题处置与举报快照 SPI 实现（归属 qa，治理只经 {@link ModerationTargetHandler} 交互）。
 */
@Component
@RequiredArgsConstructor
public class QuestionModerationHandler implements ModerationTargetHandler {

    private final QuestionService questionService;
    private final ContentOwnershipMapper ownershipMapper;

    @Override
    public String targetType() {
        return ReportTargetType.QUESTION;
    }

    @Override
    public TargetSnapshot snapshot(Long targetId, Long reporterId) {
        QuestionRef ref = questionService.reportRef(targetId);
        return new TargetSnapshot(ref.authorId(), ref.title(), null);
    }

    @Override
    public AdminTargetRef adminRef(Long targetId) {
        QuestionAdminRef ref = questionService.adminRef(targetId);
        return new AdminTargetRef(ref.id(), ref.authorId(), ref.title(), ref.status(),
                ref.isPinned(), ref.isFeatured(), ref.isLocked(),
                new TargetParents(null, ref.id(), null, null, null, null));
    }

    @Override
    public TargetOwnership ownership(Long targetId) {
        ContentOwnershipRow row = ownershipMapper.selectQuestionOwnership(targetId);
        return row == null ? null
                : new TargetOwnership(targetId, row.getAuthorId(), Boolean.TRUE.equals(row.getDeleted()));
    }

    @Override
    public AdminTargetRef applyFlag(Long targetId, Flag flag, boolean value) {
        switch (flag) {
            case PIN -> questionService.setPinned(targetId, value);
            case FEATURE -> questionService.setFeatured(targetId, value);
            case HIDE -> questionService.setHidden(targetId, value);
            case LOCK -> questionService.setLocked(targetId, value);
        }
        return adminRef(targetId);
    }

    @Override
    public void delete(Long targetId) {
        questionService.moderateDelete(targetId);
    }

    @Override
    public ModerationQueuePage reviewPage(int page, int pageSize) {
        PageResult<QuestionReviewItem> result = questionService.reviewPage(page, pageSize);
        List<ModerationQueueItem> items = result.list().stream().map(QuestionModerationHandler::toQueueItem).toList();
        return new ModerationQueuePage(items, result.total(), result.page(), result.pageSize());
    }

    @Override
    public int countPendingReview() {
        return questionService.countPendingReview();
    }

    @Override
    public AdminTargetRef approve(Long targetId) {
        questionService.approveReview(targetId);
        return adminRef(targetId);
    }

    @Override
    public AdminTargetRef reject(Long targetId, String note) {
        questionService.rejectReview(targetId, note);
        return adminRef(targetId);
    }

    @Override
    public AdminTargetRef approveRejected(Long targetId) {
        // 申诉通过后恢复发布：仅接受 REJECTED -> PUBLISHED，幂等语义见 QuestionService#approveRejectedFromAppeal
        questionService.approveRejectedFromAppeal(targetId);
        return adminRef(targetId);
    }

    private static ModerationQueueItem toQueueItem(QuestionReviewItem item) {
        QuestionReviewItem.Author a = item.author();
        AuthorRef author = a == null
                ? new AuthorRef(null, null, null, null)
                : new AuthorRef(a.id(), a.nickname(), a.avatarUrl(), a.role());
        return new ModerationQueueItem(ReportTargetType.QUESTION, item.id(), item.title(), item.summary(),
                author, item.createdAt());
    }
}
