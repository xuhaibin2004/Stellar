package com.stellarloft.content.service;

import com.stellarloft.common.api.PageResult;
import com.stellarloft.content.map.ContentOwnershipMapper;
import com.stellarloft.content.map.ContentOwnershipRow;
import com.stellarloft.content.vo.PostAdminRef;
import com.stellarloft.content.vo.PostRef;
import com.stellarloft.content.vo.PostReviewItem;
import com.stellarloft.content.service.PostService;
import com.stellarloft.moderation.api.ModerationTargetHandler;
import com.stellarloft.moderation.api.ReportTargetType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 帖子处置与举报快照 SPI 实现（归属 content，治理只经 {@link ModerationTargetHandler} 交互）。
 */
@Component
@RequiredArgsConstructor
public class PostModerationHandler implements ModerationTargetHandler {

    private final PostService postService;
    private final ContentOwnershipMapper ownershipMapper;

    @Override
    public String targetType() {
        return ReportTargetType.POST;
    }

    @Override
    public TargetSnapshot snapshot(Long targetId, Long reporterId) {
        PostRef ref = postService.reportRef(targetId);
        return new TargetSnapshot(ref.authorId(), ref.title(), null);
    }

    @Override
    public AdminTargetRef adminRef(Long targetId) {
        PostAdminRef ref = postService.adminRef(targetId);
        return new AdminTargetRef(ref.id(), ref.authorId(), ref.title(), ref.status(),
                ref.isPinned(), ref.isFeatured(), ref.isLocked(),
                new TargetParents(ref.id(), null, null, null, null, null));
    }

    @Override
    public TargetOwnership ownership(Long targetId) {
        ContentOwnershipRow row = ownershipMapper.selectPostOwnership(targetId);
        return row == null ? null
                : new TargetOwnership(targetId, row.getAuthorId(), Boolean.TRUE.equals(row.getDeleted()));
    }

    @Override
    public AdminTargetRef applyFlag(Long targetId, Flag flag, boolean value) {
        switch (flag) {
            case PIN -> postService.setPinned(targetId, value);
            case FEATURE -> postService.setFeatured(targetId, value);
            case HIDE -> postService.setHidden(targetId, value);
            case LOCK -> postService.setLocked(targetId, value);
        }
        return adminRef(targetId);
    }

    @Override
    public void delete(Long targetId) {
        postService.moderateDelete(targetId);
    }

    @Override
    public ModerationQueuePage reviewPage(int page, int pageSize) {
        PageResult<PostReviewItem> result = postService.reviewPage(page, pageSize);
        List<ModerationQueueItem> items = result.list().stream().map(PostModerationHandler::toQueueItem).toList();
        return new ModerationQueuePage(items, result.total(), result.page(), result.pageSize());
    }

    @Override
    public int countPendingReview() {
        return postService.countPendingReview();
    }

    @Override
    public AdminTargetRef approve(Long targetId) {
        postService.approveReview(targetId);
        return adminRef(targetId);
    }

    @Override
    public AdminTargetRef reject(Long targetId, String note) {
        postService.rejectReview(targetId, note);
        return adminRef(targetId);
    }

    @Override
    public AdminTargetRef approveRejected(Long targetId) {
        // 申诉通过后恢复发布：仅接受 REJECTED -> PUBLISHED，幂等语义见 PostService#approveRejectedFromAppeal
        postService.approveRejectedFromAppeal(targetId);
        return adminRef(targetId);
    }

    private static ModerationQueueItem toQueueItem(PostReviewItem item) {
        PostReviewItem.Author a = item.author();
        AuthorRef author = a == null
                ? new AuthorRef(null, null, null, null)
                : new AuthorRef(a.id(), a.nickname(), a.avatarUrl(), a.role());
        return new ModerationQueueItem(ReportTargetType.POST, item.id(), item.title(), item.summary(),
                author, item.createdAt());
    }
}
