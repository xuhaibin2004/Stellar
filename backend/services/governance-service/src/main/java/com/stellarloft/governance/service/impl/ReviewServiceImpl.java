package com.stellarloft.governance.service.impl;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.governance.client.UserFacade;
import com.stellarloft.governance.converter.ReviewConverter;
import com.stellarloft.governance.domain.service.ModerationTargetRegistry;
import com.stellarloft.governance.dto.BatchItemOutcome;
import com.stellarloft.governance.dto.BatchOperationResponse;
import com.stellarloft.governance.dto.BatchReviewRequest;
import com.stellarloft.governance.dto.TargetKey;
import com.stellarloft.governance.event.ContentReviewedEvent;
import com.stellarloft.governance.service.ModerationAuditTemplate;
import com.stellarloft.governance.service.ReviewCounts;
import com.stellarloft.governance.service.ReviewService;
import com.stellarloft.governance.vo.AdminReportItem;
import com.stellarloft.governance.vo.ModerationResultResponse;
import com.stellarloft.governance.vo.ReviewQueueItem;
import com.stellarloft.identity.api.UserBrief;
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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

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

    /** 批量审核的类型组固定顺序：POST → QUESTION → ANSWER */
    private static final List<String> REVIEW_TYPES = List.of(ReportTargetType.POST, ReportTargetType.QUESTION,
            ReportTargetType.ANSWER);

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
    public ModerationResultResponse approve(String targetType, Long targetId, Long operatorId, String note) {
        String type = resolveType(targetType);
        final Long id = requireId(targetId);
        ModerationTargetHandler handler = registry.of(type);
        AdminTargetRef before = assertReviewerAllowed(handler, id, operatorId);
        String detail = note == null || note.isBlank() ? "审核通过" : note.trim();
        String action = approveActionOf(type);
        AdminTargetRef after = auditTemplate.execute(operatorId, action, type, id, detail,
                () -> handler.approve(id),
                () -> publishReviewedEvent(type, id, before.authorId(), before.title(), true, null));
        log.info("审核通过: type={}, targetId={}, operatorId={}", type, id, operatorId);
        return toResult(type, after);
    }

    @Override
    public ModerationResultResponse reject(String targetType, Long targetId, Long operatorId, String note) {
        String trimmed = note == null ? "" : note.trim();
        if (trimmed.isEmpty() || trimmed.length() > MAX_REVIEW_NOTE) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "请填写驳回原因");
        }
        String type = resolveType(targetType);
        final Long id = requireId(targetId);
        ModerationTargetHandler handler = registry.of(type);
        AdminTargetRef before = assertReviewerAllowed(handler, id, operatorId);
        String action = rejectActionOf(type);
        AdminTargetRef after = auditTemplate.execute(operatorId, action, type, id, trimmed,
                () -> handler.reject(id, trimmed),
                () -> publishReviewedEvent(type, id, before.authorId(), before.title(), false, trimmed));
        log.info("审核驳回: type={}, targetId={}, operatorId={}", type, id, operatorId);
        return toResult(type, after);
    }

    @Override
    public BatchOperationResponse batchReview(Long operatorId, BatchReviewRequest request) {
        boolean approve = resolveDecision(request.decision());
        String trimmedNote = resolveNote(approve, request.note());

        // 归一：类型白名单 + 目标 ID 校验 + 去重（组内 ASC），执行按类型组固定顺序
        Map<String, Set<Long>> byType = normalizeReviewItems(request.items());

        // 整单参数校验通过后、进入批量循环前做一次 O(1) 实时校验：
        // 被降级 / 停用 / 已注销的旧版主 JWT 必须在写任何一条审计之前整单拒绝。
        UserBrief operator = requireReviewingOperator(operatorId);
        boolean isAdmin = UserRole.ADMIN.equals(operator.role());

        // O(1) 批量预检（无事务）：每类型一次批量 adminRefs + 全批一次 fail-closed 批量角色查询
        Map<String, Map<Long, AdminTargetRef>> refsByType = new HashMap<>();
        Set<Long> authorIds = new HashSet<>();
        for (Map.Entry<String, Set<Long>> entry : byType.entrySet()) {
            Map<Long, AdminTargetRef> refs = registry.of(entry.getKey()).adminRefs(entry.getValue());
            refsByType.put(entry.getKey(), refs);
            for (AdminTargetRef ref : refs.values()) {
                if (ref.authorId() != null) {
                    authorIds.add(ref.authorId());
                }
            }
        }
        Map<Long, String> authorRoles = authorIds.isEmpty() ? Map.of() : userService.rolesOf(authorIds);

        List<BatchItemOutcome> items = new ArrayList<>();
        int succeeded = 0;
        for (String type : REVIEW_TYPES) {
            Set<Long> ids = byType.get(type);
            if (ids == null) {
                continue;
            }
            ModerationTargetHandler handler = registry.of(type);
            Map<Long, AdminTargetRef> refs = refsByType.get(type);
            String action = approve ? approveActionOf(type) : rejectActionOf(type);
            String detail = approve
                    ? (request.note() == null || request.note().isBlank() ? "审核通过" : request.note().trim())
                    : trimmedNote;
            for (Long id : ids) {
                AdminTargetRef before = refs.get(id);
                if (before == null || before.authorId() == null) {
                    items.add(BatchItemOutcome.failed(type, id, ErrorCode.NOT_FOUND.getCode(), "目标不存在"));
                    continue;
                }
                if (before.authorId().equals(operatorId)) {
                    items.add(BatchItemOutcome.failed(type, id, ErrorCode.VALIDATION_FAILED.getCode(),
                            "不能审核自己提交的内容"));
                    continue;
                }
                // authorRoles 缺键 = 作者已注销 → 放行（镜像单条 roleOf 20004 豁免）
                String authorRole = authorRoles.get(before.authorId());
                if (!isAdmin && authorRole != null && !UserRole.USER.equals(authorRole)) {
                    items.add(BatchItemOutcome.failed(type, id, ErrorCode.FORBIDDEN.getCode(),
                            "版主只能审核普通用户的内容"));
                    continue;
                }
                try {
                    auditTemplate.execute(operatorId, action, type, id, detail,
                            approve ? () -> handler.approve(id) : () -> handler.reject(id, trimmedNote),
                            () -> publishReviewedEvent(type, id, before.authorId(), before.title(), approve,
                                    approve ? null : trimmedNote));
                    items.add(BatchItemOutcome.resolved(type, id));
                    succeeded++;
                } catch (BizException e) {
                    items.add(BatchItemOutcome.failed(type, id, e.getErrorCode().getCode(), e.getMessage()));
                }
            }
        }
        int failed = items.size() - succeeded;
        log.info("批量审核完成: operatorId={}, total={}, succeeded={}, failed={}",
                operatorId, items.size(), succeeded, failed);
        return new BatchOperationResponse(items.size(), succeeded, 0, failed, items);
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

    /** decision 归一（trim + 大写）：APPROVE / REJECT 二选一，否则整单 10001 */
    private static boolean resolveDecision(String decision) {
        String normalized = decision == null ? "" : decision.trim().toUpperCase(Locale.ROOT);
        return switch (normalized) {
            case "APPROVE" -> true;
            case "REJECT" -> false;
            default -> throw new BizException(ErrorCode.VALIDATION_FAILED, "decision 仅支持 APPROVE / REJECT");
        };
    }

    /** 备注归一：REJECT 必填 1-255（镜像单条 reject）；APPROVE 可选 */
    private static String resolveNote(boolean approve, String note) {
        String trimmed = note == null ? "" : note.trim();
        if (!approve && (trimmed.isEmpty() || trimmed.length() > MAX_REVIEW_NOTE)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "请填写驳回原因");
        }
        return trimmed;
    }

    /** 批量审核 items 归一：仅 POST / QUESTION / ANSWER；targetId 非空 > 0；TreeSet 去重保 ASC */
    private static Map<String, Set<Long>> normalizeReviewItems(List<TargetKey> items) {
        Map<String, Set<Long>> byType = new LinkedHashMap<>();
        for (TargetKey item : items) {
            String type = item.targetType() == null ? "" : item.targetType().trim().toUpperCase(Locale.ROOT);
            if (!REVIEW_TYPES.contains(type)) {
                throw new BizException(ErrorCode.VALIDATION_FAILED, "批量审核仅支持 POST / QUESTION / ANSWER");
            }
            if (item.targetId() == null || item.targetId() <= 0) {
                throw new BizException(ErrorCode.VALIDATION_FAILED, "目标 ID 不合法");
            }
            byType.computeIfAbsent(type, k -> new TreeSet<>()).add(item.targetId());
        }
        return byType;
    }

    private static String approveActionOf(String type) {
        return switch (type) {
            case ReportTargetType.POST -> ModerationAction.POST_APPROVE;
            case ReportTargetType.QUESTION -> ModerationAction.QUESTION_APPROVE;
            default -> ModerationAction.ANSWER_APPROVE;
        };
    }

    private static String rejectActionOf(String type) {
        return switch (type) {
            case ReportTargetType.POST -> ModerationAction.POST_REJECT;
            case ReportTargetType.QUESTION -> ModerationAction.QUESTION_REJECT;
            default -> ModerationAction.ANSWER_REJECT;
        };
    }

    /**
     * 单条审核的操作者与目标校验。
     *
     * <ol>
     *   <li>操作者实时验活 + 验角色（不信任 JWT role）；</li>
     *   <li>目标必须存在，且不能审核自己提交的内容；</li>
     *   <li>非 ADMIN 操作者只能审核 USER 作者的内容；作者已注销（identity 返回 20004）放行，
     *       其他异常（identity 不可用等）fail-closed 上抛。</li>
     * </ol>
     */
    private AdminTargetRef assertReviewerAllowed(ModerationTargetHandler handler, Long targetId,
                                                 Long operatorId) {
        UserBrief operator = requireReviewingOperator(operatorId);
        AdminTargetRef ref = handler.adminRef(targetId);
        if (ref == null || ref.authorId() == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "目标不存在");
        }
        Long authorId = ref.authorId();
        if (authorId.equals(operatorId)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "不能审核自己提交的内容");
        }
        if (UserRole.ADMIN.equals(operator.role())) {
            return ref;
        }
        String authorRole;
        try {
            authorRole = userService.roleOf(authorId);
        } catch (BizException e) {
            // 待审期间作者注销：镜像 ModerationServiceImpl.assertCanModerate 的 20004 豁免，
            // 否则队列会因一条已注销作者的内容永久断链。其他错误必须原样上抛（fail-closed）。
            if (e.getErrorCode() == ErrorCode.NOT_FOUND) {
                return ref;
            }
            throw e;
        }
        if (!UserRole.USER.equals(authorRole)) {
            throw new BizException(ErrorCode.FORBIDDEN, "版主只能审核普通用户的内容");
        }
        return ref;
    }

    /**
     * 操作者实时断言：存在且 ACTIVE、角色为 ADMIN / MODERATOR；NOT_FOUND 转 403。
     *
     * <p>与 {@code ModerationServiceImpl.requireGoverningOperator} 同口径：JWT 里的 role 最长会陈旧
     * 一个 access token 生命周期，降级 / 停用 / 封禁必须在下一次审核时立刻生效。
     */
    private UserBrief requireReviewingOperator(Long operatorId) {
        if (operatorId == null) {
            throw new BizException(ErrorCode.FORBIDDEN, "无权限执行审核操作");
        }
        UserBrief operator;
        try {
            operator = userService.requireActiveUser(operatorId);
        } catch (BizException e) {
            if (e.getErrorCode() == ErrorCode.NOT_FOUND) {
                throw new BizException(ErrorCode.FORBIDDEN, "无权限执行审核操作");
            }
            throw e;
        }
        if (operator == null) {
            throw new BizException(ErrorCode.FORBIDDEN, "无权限执行审核操作");
        }
        if (!UserRole.ADMIN.equals(operator.role()) && !UserRole.MODERATOR.equals(operator.role())) {
            throw new BizException(ErrorCode.FORBIDDEN, "无权限执行审核操作");
        }
        return operator;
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
