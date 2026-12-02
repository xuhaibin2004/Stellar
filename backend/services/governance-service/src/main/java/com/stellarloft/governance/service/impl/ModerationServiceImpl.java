package com.stellarloft.governance.service.impl;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.governance.client.UserFacade;
import com.stellarloft.governance.converter.ReviewConverter;
import com.stellarloft.governance.domain.service.ModerationTargetRegistry;
import com.stellarloft.governance.dto.BatchItemOutcome;
import com.stellarloft.governance.dto.BatchModerationRequest;
import com.stellarloft.governance.dto.BatchOperationResponse;
import com.stellarloft.governance.dto.TargetKey;
import com.stellarloft.governance.event.ContentModeratedEvent;
import com.stellarloft.governance.service.ModerationAuditTemplate;
import com.stellarloft.governance.service.ModerationService;
import com.stellarloft.governance.service.ReportService;
import com.stellarloft.governance.vo.ModerationResultResponse;
import com.stellarloft.identity.api.UserBrief;
import com.stellarloft.identity.api.UserRole;
import com.stellarloft.moderation.api.ModerationAction;
import com.stellarloft.moderation.api.ModerationTargetHandler;
import com.stellarloft.moderation.api.ModerationTargetHandler.AdminTargetRef;
import com.stellarloft.moderation.api.ModerationTargetHandler.Flag;
import com.stellarloft.moderation.api.ModerationTargetHandler.TargetParents;
import com.stellarloft.moderation.api.ReportTargetType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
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
 * 内容处置编排实现。
 *
 * <p>远程读取/角色校验在事务外；处置动作通过审计状态机的短事务记录 PENDING/SUCCESS/FAILED，
 * 不再在数据库事务内等待 content/identity 的 RPC。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ModerationServiceImpl implements ModerationService {

    /** 批量处置的类型组固定顺序：POST → QUESTION → ANSWER → COMMENT → ANSWER_COMMENT → QUESTION_COMMENT */
    private static final List<String> BATCH_MODERATION_TYPES = List.of(ReportTargetType.POST,
            ReportTargetType.QUESTION, ReportTargetType.ANSWER, ReportTargetType.COMMENT,
            ReportTargetType.ANSWER_COMMENT, ReportTargetType.QUESTION_COMMENT);

    private final ModerationTargetRegistry registry;
    private final UserFacade userService;
    private final ModerationAuditTemplate auditTemplate;
    private final ApplicationEventPublisher eventPublisher;
    /** ObjectProvider 断开 ReportService ↔ ModerationService 的依赖环；放最后保证构造参数顺序 */
    private final ObjectProvider<ReportService> reportServiceProvider;

    @Override
    public ModerationResultResponse pinPost(Long operatorId, Long postId, boolean pinned, String reason) {
        return applyFlag(ReportTargetType.POST, operatorId, postId, Flag.PIN, pinned, reason,
                ModerationAction.POST_PIN, ModerationAction.POST_UNPIN, "置顶", "取消置顶", true);
    }

    @Override
    public ModerationResultResponse featurePost(Long operatorId, Long postId, boolean featured, String reason) {
        return applyFlag(ReportTargetType.POST, operatorId, postId, Flag.FEATURE, featured, reason,
                ModerationAction.POST_FEATURE, ModerationAction.POST_UNFEATURE, "加精", "取消加精", true);
    }

    @Override
    public ModerationResultResponse hidePost(Long operatorId, Long postId, boolean hidden, String reason) {
        return applyFlag(ReportTargetType.POST, operatorId, postId, Flag.HIDE, hidden, reason,
                ModerationAction.POST_HIDE, ModerationAction.POST_UNHIDE, "隐藏", "恢复显示", true);
    }

    @Override
    public ModerationResultResponse lockPost(Long operatorId, Long postId, boolean locked, String reason) {
        return applyFlag(ReportTargetType.POST, operatorId, postId, Flag.LOCK, locked, reason,
                ModerationAction.POST_LOCK, ModerationAction.POST_UNLOCK, "锁定", "解锁", true);
    }

    @Override
    public void deletePost(Long operatorId, Long postId, String reason) {
        deleteTarget(ReportTargetType.POST, operatorId, postId, ModerationAction.POST_DELETE, reason, true);
    }

    @Override
    public ModerationResultResponse pinQuestion(Long operatorId, Long questionId, boolean pinned, String reason) {
        return applyFlag(ReportTargetType.QUESTION, operatorId, questionId, Flag.PIN, pinned, reason,
                ModerationAction.QUESTION_PIN, ModerationAction.QUESTION_UNPIN, "置顶", "取消置顶", true);
    }

    @Override
    public ModerationResultResponse featureQuestion(Long operatorId, Long questionId, boolean featured, String reason) {
        return applyFlag(ReportTargetType.QUESTION, operatorId, questionId, Flag.FEATURE, featured, reason,
                ModerationAction.QUESTION_FEATURE, ModerationAction.QUESTION_UNFEATURE, "加精", "取消加精", true);
    }

    @Override
    public ModerationResultResponse hideQuestion(Long operatorId, Long questionId, boolean hidden, String reason) {
        return applyFlag(ReportTargetType.QUESTION, operatorId, questionId, Flag.HIDE, hidden, reason,
                ModerationAction.QUESTION_HIDE, ModerationAction.QUESTION_UNHIDE, "隐藏", "恢复显示", true);
    }

    @Override
    public ModerationResultResponse lockQuestion(Long operatorId, Long questionId, boolean locked, String reason) {
        return applyFlag(ReportTargetType.QUESTION, operatorId, questionId, Flag.LOCK, locked, reason,
                ModerationAction.QUESTION_LOCK, ModerationAction.QUESTION_UNLOCK, "锁定", "解锁", true);
    }

    @Override
    public void deleteQuestion(Long operatorId, Long questionId, String reason) {
        deleteTarget(ReportTargetType.QUESTION, operatorId, questionId,
                ModerationAction.QUESTION_DELETE, reason, true);
    }

    @Override
    public ModerationResultResponse hideAnswer(Long operatorId, Long answerId, boolean hidden, String reason) {
        return applyFlag(ReportTargetType.ANSWER, operatorId, answerId, Flag.HIDE, hidden, reason,
                ModerationAction.ANSWER_HIDE, ModerationAction.ANSWER_UNHIDE, "隐藏", "恢复显示", false);
    }

    @Override
    public void deleteAnswer(Long operatorId, Long answerId, String reason) {
        deleteTarget(ReportTargetType.ANSWER, operatorId, answerId, ModerationAction.ANSWER_DELETE, reason, true);
    }

    @Override
    public void deleteComment(Long operatorId, Long commentId, String reason) {
        deleteTarget(ReportTargetType.COMMENT, operatorId, commentId,
                ModerationAction.COMMENT_DELETE, reason, true);
    }

    @Override
    public void deleteAnswerComment(Long operatorId, Long answerCommentId, String reason) {
        deleteTarget(ReportTargetType.ANSWER_COMMENT, operatorId, answerCommentId,
                ModerationAction.ANSWER_COMMENT_DELETE, reason, true);
    }

    @Override
    public void deleteQuestionComment(Long operatorId, Long questionCommentId, String reason) {
        deleteTarget(ReportTargetType.QUESTION_COMMENT, operatorId, questionCommentId,
                ModerationAction.QUESTION_COMMENT_DELETE, reason, true);
    }

    @Override
    public void deleteMessage(Long operatorId, Long messageId, String reason) {
        deleteTarget(ReportTargetType.MESSAGE, operatorId, messageId,
                ModerationAction.MESSAGE_DELETE, reason, false);
    }

    @Override
    public void applyTargetAction(Long operatorId, String targetType, Long targetId, String action, String reason) {
        boolean hide = switch (action == null ? "" : action.trim().toUpperCase(Locale.ROOT)) {
            case "HIDE" -> true;
            case "DELETE" -> false;
            default -> throw new BizException(ErrorCode.VALIDATION_FAILED, "目标处置动作仅支持 HIDE / DELETE");
        };
        // 预检与单条方法共享：registry.of → adminRef → assertCanModerate；随后直接走执行体并关闭收敛钩子
        // （收敛由举报受理自己的短事务统一完成，避免把主工单提前收敛掉）
        ModerationTargetHandler handler = registry.of(targetType);
        AdminTargetRef before = handler.adminRef(targetId);
        assertCanModerate(operatorId, before.authorId());
        if (hide) {
            switch (targetType) {
                case ReportTargetType.POST -> doApplyFlag(ReportTargetType.POST, operatorId, targetId, Flag.HIDE,
                        true, reason, ModerationAction.POST_HIDE, ModerationAction.POST_UNHIDE,
                        "隐藏", "恢复显示", true, before, false);
                case ReportTargetType.QUESTION -> doApplyFlag(ReportTargetType.QUESTION, operatorId, targetId,
                        Flag.HIDE, true, reason, ModerationAction.QUESTION_HIDE, ModerationAction.QUESTION_UNHIDE,
                        "隐藏", "恢复显示", true, before, false);
                case ReportTargetType.ANSWER -> doApplyFlag(ReportTargetType.ANSWER, operatorId, targetId, Flag.HIDE,
                        true, reason, ModerationAction.ANSWER_HIDE, ModerationAction.ANSWER_UNHIDE,
                        "隐藏", "恢复显示", false, before, false);
                case ReportTargetType.COMMENT, ReportTargetType.ANSWER_COMMENT, ReportTargetType.QUESTION_COMMENT ->
                        throw new BizException(ErrorCode.VALIDATION_FAILED, "评论仅支持删除处置");
                case ReportTargetType.MESSAGE ->
                        throw new BizException(ErrorCode.VALIDATION_FAILED, "私信仅支持删除处置");
                default -> throw new BizException(ErrorCode.VALIDATION_FAILED, "该目标类型不支持内容处置");
            }
            return;
        }
        switch (targetType) {
            case ReportTargetType.POST -> doDeleteTarget(ReportTargetType.POST, operatorId, targetId,
                    ModerationAction.POST_DELETE, reason, true, before, false);
            case ReportTargetType.QUESTION -> doDeleteTarget(ReportTargetType.QUESTION, operatorId, targetId,
                    ModerationAction.QUESTION_DELETE, reason, true, before, false);
            case ReportTargetType.ANSWER -> doDeleteTarget(ReportTargetType.ANSWER, operatorId, targetId,
                    ModerationAction.ANSWER_DELETE, reason, true, before, false);
            case ReportTargetType.COMMENT -> doDeleteTarget(ReportTargetType.COMMENT, operatorId, targetId,
                    ModerationAction.COMMENT_DELETE, reason, true, before, false);
            case ReportTargetType.ANSWER_COMMENT -> doDeleteTarget(ReportTargetType.ANSWER_COMMENT, operatorId,
                    targetId, ModerationAction.ANSWER_COMMENT_DELETE, reason, true, before, false);
            case ReportTargetType.QUESTION_COMMENT -> doDeleteTarget(ReportTargetType.QUESTION_COMMENT, operatorId,
                    targetId, ModerationAction.QUESTION_COMMENT_DELETE, reason, true, before, false);
            case ReportTargetType.MESSAGE -> doDeleteTarget(ReportTargetType.MESSAGE, operatorId, targetId,
                    ModerationAction.MESSAGE_DELETE, reason, false, before, false);
            default -> throw new BizException(ErrorCode.VALIDATION_FAILED, "该目标类型不支持内容处置");
        }
    }

    @Override
    public BatchOperationResponse batchModerate(Long operatorId, BatchModerationRequest request) {
        String action = normalizeModerationAction(request.action());
        boolean converge = request.convergePendingReports() == null || request.convergePendingReports();
        Map<String, Set<Long>> byType = normalizeModerationItems(request.items());
        // 能力矩阵 fail-fast：违例整单 10001，此阶段零执行
        assertCapabilityMatrix(action, byType);

        // 预检（无事务）：操作者一次、每类型一次批量 adminRefs、作者角色全批一次
        UserBrief operator = requireGoverningOperator(operatorId);
        boolean isAdmin = UserRole.ADMIN.equals(operator.role());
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

        // 执行：按（类型组, targetId ASC）逐条独立短事务；单项失败只记该项结果
        List<BatchItemOutcome> items = new ArrayList<>();
        int succeeded = 0;
        for (String type : BATCH_MODERATION_TYPES) {
            Set<Long> ids = byType.get(type);
            if (ids == null) {
                continue;
            }
            Map<Long, AdminTargetRef> refs = refsByType.get(type);
            for (Long id : ids) {
                AdminTargetRef before = refs.get(id);
                if (before == null) {
                    items.add(BatchItemOutcome.failed(type, id, ErrorCode.NOT_FOUND.getCode(), "目标不存在"));
                    continue;
                }
                // 镜像 assertCanModerate 的角色分类：authorId=null 或 authorRoles 缺键（已注销）→ 放行
                Long authorId = before.authorId();
                if (!isAdmin && authorId != null) {
                    String authorRole = authorId.equals(operatorId)
                            ? operator.role()
                            : authorRoles.get(authorId);
                    if (authorRole != null && !UserRole.USER.equals(authorRole)) {
                        items.add(BatchItemOutcome.failed(type, id, ErrorCode.FORBIDDEN.getCode(),
                                "版主只能处置普通用户的内容"));
                        continue;
                    }
                }
                try {
                    if ("DELETE".equals(action)) {
                        doDeleteTarget(type, operatorId, id, deleteActionOf(type), request.reason(), true,
                                before, converge);
                    } else {
                        FlagSpec spec = flagSpecOf(type, action);
                        doApplyFlag(type, operatorId, id, spec.flag(), spec.value(), request.reason(),
                                spec.trueAction(), spec.falseAction(), spec.trueVerb(), spec.falseVerb(),
                                spec.includeFlags(), before, converge);
                    }
                    items.add(BatchItemOutcome.resolved(type, id));
                    succeeded++;
                } catch (BizException e) {
                    items.add(BatchItemOutcome.failed(type, id, e.getErrorCode().getCode(), e.getMessage()));
                }
            }
        }
        int failed = items.size() - succeeded;
        log.info("批量处置完成: operatorId={}, action={}, total={}, succeeded={}, failed={}",
                operatorId, action, items.size(), succeeded, failed);
        return new BatchOperationResponse(items.size(), succeeded, 0, failed, items);
    }

    /** 单条处置入口保持原签名：预检（adminRef + 角色断言）后委托 doApplyFlag 并开启收敛钩子 */
    private ModerationResultResponse applyFlag(String targetType, Long operatorId, Long targetId, Flag flag,
                                               boolean value, String reason, String trueAction, String falseAction,
                                               String trueVerb, String falseVerb, boolean includeFlags) {
        ModerationTargetHandler handler = registry.of(targetType);
        AdminTargetRef before = handler.adminRef(targetId);
        assertCanModerate(operatorId, before.authorId());
        return doApplyFlag(targetType, operatorId, targetId, flag, value, reason, trueAction, falseAction,
                trueVerb, falseVerb, includeFlags, before, true);
    }

    /**
     * 标志位处置执行体（预检已由调用方完成）。
     *
     * @param convergeReports HIDE 且置 true 成功后是否联动收敛同目标 PENDING 举报（举报受理路径必须传 false）
     */
    private ModerationResultResponse doApplyFlag(String targetType, Long operatorId, Long targetId, Flag flag,
                                                 boolean value, String reason, String trueAction, String falseAction,
                                                 String trueVerb, String falseVerb, boolean includeFlags,
                                                 AdminTargetRef before, boolean convergeReports) {
        ModerationTargetHandler handler = registry.of(targetType);
        String action = value ? trueAction : falseAction;
        AdminTargetRef after = auditTemplate.execute(operatorId, action, targetType, targetId, reason,
                () -> handler.applyFlag(targetId, flag, value),
                () -> publishContent(operatorId, targetType, before, value ? trueVerb : falseVerb));
        ModerationResultResponse result = ReviewConverter.toModerationResult(targetType, after.id(), after.status(),
                includeFlags ? after.pinned() : null,
                includeFlags ? after.featured() : null,
                includeFlags ? after.locked() : null);
        if (convergeReports && Flag.HIDE.equals(flag) && value) {
            convergePendingReports(operatorId, targetType, targetId, reason);
        }
        return result;
    }

    /** 单条删除入口保持原签名：预检（adminRef + 角色断言）后委托 doDeleteTarget 并开启收敛钩子 */
    private void deleteTarget(String targetType, Long operatorId, Long targetId, String action, String reason,
                              boolean notify) {
        ModerationTargetHandler handler = registry.of(targetType);
        AdminTargetRef before = handler.adminRef(targetId);
        assertCanModerate(operatorId, before.authorId());
        doDeleteTarget(targetType, operatorId, targetId, action, reason, notify, before, true);
    }

    /**
     * 删除执行体（预检已由调用方完成）。
     *
     * @param convergeReports 成功后是否联动收敛同目标 PENDING 举报（举报受理路径必须传 false）
     */
    private void doDeleteTarget(String targetType, Long operatorId, Long targetId, String action, String reason,
                                boolean notify, AdminTargetRef before, boolean convergeReports) {
        ModerationTargetHandler handler = registry.of(targetType);
        auditTemplate.execute(operatorId, action, targetType, targetId, reason,
                () -> {
                    handler.delete(targetId);
                    return null;
                },
                notify ? () -> publishContent(operatorId, targetType, before, "删除") : null);
        if (convergeReports) {
            convergePendingReports(operatorId, targetType, targetId, reason);
        }
    }

    /**
     * 直接处置联动收敛钩子（治理运营轮次新增）：fail-soft，任何异常只记 WARN，
     * 绝不影响已成功的主处置结果；收敛委托给举报服务在同目标 PENDING 工单上统一完成。
     */
    private void convergePendingReports(Long operatorId, String targetType, Long targetId, String reason) {
        try {
            int converged = reportServiceProvider.getObject()
                    .convergeByTargetModeration(operatorId, targetType, targetId, reason);
            if (converged > 0) {
                log.info("内容处置联动收敛举报: type={}, targetId={}, count={}", targetType, targetId, converged);
            }
        } catch (RuntimeException e) {
            log.warn("内容处置联动收敛举报失败（不影响处置结果）: type={}, targetId={}", targetType, targetId, e);
        }
    }

    /** action 归一（trim + 大写）：九个处置动作白名单，否则整单 10001 */
    private static String normalizeModerationAction(String action) {
        String normalized = action == null ? "" : action.trim().toUpperCase(Locale.ROOT);
        return switch (normalized) {
            case "HIDE", "UNHIDE", "LOCK", "UNLOCK", "PIN", "UNPIN", "FEATURE", "UNFEATURE", "DELETE" -> normalized;
            default -> throw new BizException(ErrorCode.VALIDATION_FAILED,
                    "action 仅支持 HIDE / UNHIDE / LOCK / UNLOCK / PIN / UNPIN / FEATURE / UNFEATURE / DELETE");
        };
    }

    /** 批量处置 items 归一：类型白名单（MESSAGE 排除）+ targetId 校验 + TreeSet 去重保 ASC */
    private static Map<String, Set<Long>> normalizeModerationItems(List<TargetKey> items) {
        Map<String, Set<Long>> byType = new LinkedHashMap<>();
        for (TargetKey item : items) {
            String type = item.targetType() == null ? "" : item.targetType().trim().toUpperCase(Locale.ROOT);
            if (!BATCH_MODERATION_TYPES.contains(type)) {
                throw new BizException(ErrorCode.VALIDATION_FAILED,
                        "批量处置仅支持 POST / QUESTION / ANSWER / COMMENT / ANSWER_COMMENT / QUESTION_COMMENT");
            }
            if (item.targetId() == null || item.targetId() <= 0) {
                throw new BizException(ErrorCode.VALIDATION_FAILED, "目标 ID 不合法");
            }
            byType.computeIfAbsent(type, k -> new TreeSet<>()).add(item.targetId());
        }
        return byType;
    }

    /**
     * 能力矩阵 fail-fast（镜像 ModerationTargetHandler 的能力表）：DELETE 六类全支持；
     * HIDE / UNHIDE 仅 POST / QUESTION / ANSWER；PIN / UNPIN / FEATURE / UNFEATURE / LOCK / UNLOCK
     * 仅 POST / QUESTION。违例整单 10001，此阶段零执行。
     */
    private static void assertCapabilityMatrix(String action, Map<String, Set<Long>> byType) {
        for (String type : byType.keySet()) {
            boolean allowed = switch (action) {
                case "DELETE" -> true;
                case "HIDE", "UNHIDE" -> ReportTargetType.POST.equals(type)
                        || ReportTargetType.QUESTION.equals(type) || ReportTargetType.ANSWER.equals(type);
                case "PIN", "UNPIN", "FEATURE", "UNFEATURE", "LOCK", "UNLOCK" ->
                        ReportTargetType.POST.equals(type) || ReportTargetType.QUESTION.equals(type);
                default -> false;
            };
            if (!allowed) {
                throw new BizException(ErrorCode.VALIDATION_FAILED, "目标类型 " + type + " 不支持 " + action + " 动作");
            }
        }
    }

    /** 批量操作者的实时断言（一次）：存在且 ACTIVE、角色为 ADMIN / MODERATOR；NOT_FOUND 转 403（镜像 assertCanModerate） */
    private UserBrief requireGoverningOperator(Long operatorId) {
        if (operatorId == null) {
            throw new BizException(ErrorCode.FORBIDDEN, "无权限执行治理操作");
        }
        UserBrief operator;
        try {
            operator = userService.requireActiveUser(operatorId);
        } catch (BizException e) {
            if (e.getErrorCode() == ErrorCode.NOT_FOUND) {
                throw new BizException(ErrorCode.FORBIDDEN, "无权限执行治理操作");
            }
            throw e;
        }
        if (operator == null) {
            throw new BizException(ErrorCode.FORBIDDEN, "无权限执行治理操作");
        }
        if (!UserRole.ADMIN.equals(operator.role()) && !UserRole.MODERATOR.equals(operator.role())) {
            throw new BizException(ErrorCode.FORBIDDEN, "无权限执行治理操作");
        }
        return operator;
    }

    /**
     * 批量处置的标志位映射（能力矩阵已保证 action×type 合法，故前缀拼接与 ModerationAction 常量一一对应：
     * POST + HIDE → POST_HIDE、QUESTION + UNPIN → QUESTION_UNPIN、ANSWER + UNHIDE → ANSWER_UNHIDE）。
     * ANSWER 仅支持标志位 HIDE，响应不携带 pin/feature/lock（与单条 hideAnswer 一致）。
     */
    private static FlagSpec flagSpecOf(String type, String action) {
        boolean includeFlags = !ReportTargetType.ANSWER.equals(type);
        return switch (action) {
            case "HIDE", "UNHIDE" -> new FlagSpec(Flag.HIDE, "HIDE".equals(action),
                    type + "_HIDE", type + "_UNHIDE", "隐藏", "恢复显示", includeFlags);
            case "LOCK", "UNLOCK" -> new FlagSpec(Flag.LOCK, "LOCK".equals(action),
                    type + "_LOCK", type + "_UNLOCK", "锁定", "解锁", includeFlags);
            case "PIN", "UNPIN" -> new FlagSpec(Flag.PIN, "PIN".equals(action),
                    type + "_PIN", type + "_UNPIN", "置顶", "取消置顶", includeFlags);
            case "FEATURE", "UNFEATURE" -> new FlagSpec(Flag.FEATURE, "FEATURE".equals(action),
                    type + "_FEATURE", type + "_UNFEATURE", "加精", "取消加精", includeFlags);
            default -> throw new IllegalStateException("批量处置能力矩阵拦截遗漏: " + action);
        };
    }

    /** 批量删除的审计动作常量（与单条 deleteX 一致；通知全开） */
    private static String deleteActionOf(String type) {
        return switch (type) {
            case ReportTargetType.POST -> ModerationAction.POST_DELETE;
            case ReportTargetType.QUESTION -> ModerationAction.QUESTION_DELETE;
            case ReportTargetType.ANSWER -> ModerationAction.ANSWER_DELETE;
            case ReportTargetType.COMMENT -> ModerationAction.COMMENT_DELETE;
            case ReportTargetType.ANSWER_COMMENT -> ModerationAction.ANSWER_COMMENT_DELETE;
            default -> ModerationAction.QUESTION_COMMENT_DELETE;
        };
    }

    /** 一对标志位动作的映射：value=true 走 trueAction/trueVerb，false 走 falseAction/falseVerb */
    private record FlagSpec(Flag flag, boolean value, String trueAction, String falseAction,
                            String trueVerb, String falseVerb, boolean includeFlags) {
    }

    private void assertCanModerate(Long operatorId, Long authorId) {
        if (operatorId == null) {
            throw new BizException(ErrorCode.FORBIDDEN, "无权限执行治理操作");
        }
        UserBrief operator;
        try {
            operator = userService.requireActiveUser(operatorId);
        } catch (BizException e) {
            if (e.getErrorCode() == ErrorCode.NOT_FOUND) {
                throw new BizException(ErrorCode.FORBIDDEN, "无权限执行治理操作");
            }
            throw e;
        }
        if (operator == null) {
            throw new BizException(ErrorCode.FORBIDDEN, "无权限执行治理操作");
        }
        boolean isAdmin = UserRole.ADMIN.equals(operator.role());
        if (!isAdmin && !UserRole.MODERATOR.equals(operator.role())) {
            throw new BizException(ErrorCode.FORBIDDEN, "无权限执行治理操作");
        }
        if (isAdmin || authorId == null) {
            return;
        }
        String authorRole;
        if (authorId.equals(operatorId)) {
            authorRole = operator.role();
        } else {
            try {
                authorRole = userService.roleOf(authorId);
            } catch (BizException e) {
                if (e.getErrorCode() == ErrorCode.NOT_FOUND) {
                    return;
                }
                throw e;
            }
        }
        if (!UserRole.USER.equals(authorRole)) {
            throw new BizException(ErrorCode.FORBIDDEN, "版主只能处置普通用户的内容");
        }
    }

    private void publishContent(Long operatorId, String targetType, AdminTargetRef before, String verb) {
        Long authorId = before.authorId();
        if (authorId == null || authorId.equals(operatorId)) {
            return;
        }
        TargetParents p = before.parents();
        eventPublisher.publishEvent(new ContentModeratedEvent(
                authorId,
                operatorId,
                targetType,
                p == null ? null : p.postId(),
                p == null ? null : p.questionId(),
                p == null ? null : p.answerId(),
                p == null ? null : p.commentId(),
                p == null ? null : p.answerCommentId(),
                p == null ? null : p.questionCommentId(),
                before.title(),
                verb));
    }
}
