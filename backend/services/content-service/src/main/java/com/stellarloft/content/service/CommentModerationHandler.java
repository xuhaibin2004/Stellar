package com.stellarloft.content.service;

import com.stellarloft.content.map.ContentOwnershipMapper;
import com.stellarloft.content.map.ContentOwnershipRow;
import com.stellarloft.content.vo.CommentRef;
import com.stellarloft.content.service.CommentService;
import com.stellarloft.moderation.api.ModerationTargetHandler;
import com.stellarloft.moderation.api.ReportTargetType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 帖子评论处置与举报快照 SPI 实现（归属 comment）。
 */
@Component
@RequiredArgsConstructor
public class CommentModerationHandler implements ModerationTargetHandler {

    private final CommentService commentService;
    private final ContentOwnershipMapper ownershipMapper;

    @Override
    public String targetType() {
        return ReportTargetType.COMMENT;
    }

    @Override
    public TargetSnapshot snapshot(Long targetId, Long reporterId) {
        CommentRef ref = commentService.reportRef(targetId);
        return new TargetSnapshot(ref.authorId(), ref.summary(), ref.postId());
    }

    @Override
    public AdminTargetRef adminRef(Long targetId) {
        CommentRef ref = commentService.adminRef(targetId);
        return new AdminTargetRef(ref.id(), ref.authorId(), null, null,
                null, null, null,
                new TargetParents(ref.postId(), null, null, ref.id(), null, null));
    }

    @Override
    public TargetOwnership ownership(Long targetId) {
        ContentOwnershipRow row = ownershipMapper.selectCommentOwnership(targetId);
        return row == null ? null
                : new TargetOwnership(targetId, row.getAuthorId(), Boolean.TRUE.equals(row.getDeleted()));
    }

    @Override
    public void delete(Long targetId) {
        commentService.moderateDelete(targetId);
    }
}