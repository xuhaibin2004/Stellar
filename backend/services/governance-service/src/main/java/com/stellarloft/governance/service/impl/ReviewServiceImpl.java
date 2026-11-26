package com.stellarloft.governance.service.impl;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.governance.client.UserFacade;
import com.stellarloft.governance.converter.ReviewConverter;
import com.stellarloft.governance.domain.service.ModerationTargetRegistry;
import com.stellarloft.governance.event.ContentReviewedEvent;
import com.stellarloft.governance.service.ModerationAuditTemplate;
import com.stellarloft.governance.service.ReviewCounts;
import com.stellarloft.governance.service.ReviewService;
import com.stellarloft.governance.vo.AdminReportItem;
import com.stellarloft.governance.vo.ModerationResultResponse;
import com.stellarloft.governance.vo.ReviewQueueItem;
import com.stellarloft.identity.api.UserRole;
import com.stellarloft.moderation.api.ModerationAction;
import com.stellarloft.moderation.api.ModerationTargetHandler;
import com.stellarloft.moderation.api.ModerationTargetHandler.AdminTargetRef;
import com.stellarloft.moderation.api.ModerationTargetHandler.AuthorRef;
import com.stellarloft.moderation.api.ModerationTargetHandler.ModerationQueueItem;
import com.stellarloft.moderation.api.ModerationTargetHandler.ModerationQueuePage;
import com.stellarloft.moderation.api.ReportTargetType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import java.util.Locale;

/**
 * 审核编排实现（审核运营轮次新增）。
 *
 * <p>远程读取/角色校验在事务外；远端状态流转与本地审计通过
 * {@link ModerationAuditTemplate} 的短事务状态机完成，不再长时间持有数据库连接。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReviewServiceImpl implements ReviewService {

    public static final int MAX_REVIEW_NOTE = 255;

    private final ModerationTargetRegistry registry;
    private final UserFacade userService;
    private final ModerationAuditTemplate auditTemplate;
    private final ApplicationEventPublisher eventPublisher;

    @Override
    public ReviewCounts counts() {
        return ReviewCounts.of(
                registry.of(ReportTargetType.POST).countPendingReview(),
                registry.of(ReportTargetType.QUESTION).countPendingReview(),
                registry.of(ReportTargetType.ANSWER).countPendingReview());
    }

    @Override
    public PageResult<ReviewQueueItem> page(String targetType, int page, int pageSize) {
        String type = resolveType(targetType);
        ModerationQueuePage queuePage = registry.of(type).reviewPage(page, pageSize);
        return mapPage(queuePage);
    }

    private static PageResult<ReviewQueueItem> mapPage(ModerationQueuePage source) {
        return new PageResult<>(
                source.items().stream().map(ReviewServiceImpl::toQueueItem).toList(),
                source.total(), source.page(), source.pageSize());
    }

    @Override
    public ModerationResultResponse approve(String targetType, Long targetId, Long operatorId,
                                            String operatorRole, String note) {
        String type = resolveType(targetType);
        final Long id = requireId(targetId);
        ModerationTargetHandler handler = registry.of(type);
        AdminTargetRef before = assertReviewerAllowed(handler, id, operatorId, operatorRole);
        String detail = note == null || note.isBlank() ? "审核通过" : note.trim();
        String action = switch (type) {
            case ReportTargetType.POST -> ModerationAction.POST_APPROVE;
            case ReportTargetType.QUESTION -> ModerationAction.QUESTION_APPROVE;
            default -> ModerationAction.ANSWER_APPROVE;
        };
        AdminTargetRef after = auditTemplate.execute(operatorId, action, type, id, detail,
                () -> handler.approve(id),
                () -> publishReviewedEvent(type, id, before.authorId(), before.title(), true, null));
        log.info("审核通过: type={}, targetId={}, operatorId={}", type, id, operatorId);
        return toResult(type, after);
    }

    @Override
    public ModerationResultResponse reject(String targetType, Long targetId, Long operatorId,
                                           String operatorRole, String note) {
        String trimmed = note == null ? "" : note.trim();
        if (trimmed.isEmpty() || trimmed.length() > MAX_REVIEW_NOTE) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "请填写驳回原因");
        }
        String type = resolveType(targetType);
        final Long id = requireId(targetId);
        ModerationTargetHandler handler = registry.of(type);
        AdminTargetRef before = assertReviewerAllowed(handler, id, operatorId, operatorRole);
        String action = switch (type) {
            case ReportTargetType.POST -> ModerationAction.POST_REJECT;
            case ReportTargetType.QUESTION -> ModerationAction.QUESTION_REJECT;
            default -> ModerationAction.ANSWER_REJECT;
        };
        AdminTargetRef after = auditTemplate.execute(operatorId, action, type, id, trimmed,
                () -> handler.reject(id, trimmed),
                () -> publishReviewedEvent(type, id, before.authorId(), before.title(), false, trimmed));
        log.info("审核驳回: type={}, targetId={}, operatorId={}", type, id, operatorId);
        return toResult(type, after);
    }

    private String resolveType(String targetType) {
        if (targetType == null || targetType.isBlank()) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "targetType 仅支持 POST / QUESTION / ANSWER");
        }
        return switch (targetType.trim().toUpperCase(Locale.ROOT)) {
            case ReportTargetType.POST -> ReportTargetType.POST;
            case ReportTargetType.QUESTION -> ReportTargetType.QUESTION;
            case ReportTargetType.ANSWER -> ReportTargetType.ANSWER;
            default -> throw new BizException(ErrorCode.VALIDATION_FAILED, "targetType 仅支持 POST / QUESTION / ANSWER");
        };
    }

    private static Long requireId(Long targetId) {
        if (targetId == null || targetId <= 0) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "目标 ID 不合法");
        }
        return targetId;
    }

    private AdminTargetRef assertReviewerAllowed(ModerationTargetHandler handler, Long targetId,
                                                 Long operatorId, String operatorRole) {
        AdminTargetRef ref = handler.adminRef(targetId);
        Long authorId = ref.authorId();
        if (authorId == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "目标不存在");
        }
        if (authorId.equals(operatorId)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "不能审核自己提交的内容");
        }
        if (!UserRole.ADMIN.equals(operatorRole)
                && !UserRole.USER.equals(userService.roleOf(authorId))) {
            throw new BizException(ErrorCode.FORBIDDEN, "版主只能审核普通用户的内容");
        }
        return ref;
    }

    private void publishReviewedEvent(String type, Long targetId, Long authorId, String title,
                                      boolean approved, String note) {
        Long postId = ReportTargetType.POST.equals(type) ? targetId : null;
        Long questionId = ReportTargetType.QUESTION.equals(type) ? targetId : null;
        Long answerId = ReportTargetType.ANSWER.equals(type) ? targetId : null;
        eventPublisher.publishEvent(new ContentReviewedEvent(type, targetId, authorId,
                title, approved, note, postId, questionId, answerId));
    }

    private static ModerationResultResponse toResult(String type, AdminTargetRef ref) {
        return ReportTargetType.ANSWER.equals(type)
                ? ReviewConverter.toModerationResult(type, ref.id(), ref.status(), null, null, null)
                : ReviewConverter.toModerationResult(type, ref.id(), ref.status(),
                ref.pinned(), ref.featured(), ref.locked());
    }

    private static ReviewQueueItem toQueueItem(ModerationQueueItem item) {
        AuthorRef a = item.author();
        AdminReportItem.TargetAuthor author = a == null
                ? new AdminReportItem.TargetAuthor(null, null, null, null)
                : new AdminReportItem.TargetAuthor(a.id(), a.nickname(), a.avatarUrl(), a.role());
        return ReviewConverter.toQueueItem(item.targetType(), item.id(), item.title(), item.summary(), author,
                item.createdAt());
    }
}
