package com.stellarloft.governance.service.impl;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.governance.client.UserFacade;
import com.stellarloft.governance.converter.ReviewConverter;
import com.stellarloft.governance.domain.service.ModerationTargetRegistry;
import com.stellarloft.governance.event.ContentModeratedEvent;
import com.stellarloft.governance.service.ModerationAuditTemplate;
import com.stellarloft.governance.service.ModerationService;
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
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

/**
 * 内容处置编排实现。
 *
 * <p>远程读取/角色校验在事务外；处置动作通过审计状态机的短事务记录 PENDING/SUCCESS/FAILED，
 * 不再在数据库事务内等待 content/identity 的 RPC。
 */
@Service
@RequiredArgsConstructor
public class ModerationServiceImpl implements ModerationService {

    private final ModerationTargetRegistry registry;
    private final UserFacade userService;
    private final ModerationAuditTemplate auditTemplate;
    private final ApplicationEventPublisher eventPublisher;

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

    private ModerationResultResponse applyFlag(String targetType, Long operatorId, Long targetId, Flag flag,
                                               boolean value, String reason, String trueAction, String falseAction,
                                               String trueVerb, String falseVerb, boolean includeFlags) {
        ModerationTargetHandler handler = registry.of(targetType);
        AdminTargetRef before = handler.adminRef(targetId);
        assertCanModerate(operatorId, before.authorId());
        String action = value ? trueAction : falseAction;
        AdminTargetRef after = auditTemplate.execute(operatorId, action, targetType, targetId, reason,
                () -> handler.applyFlag(targetId, flag, value),
                () -> publishContent(operatorId, targetType, before, value ? trueVerb : falseVerb));
        return ReviewConverter.toModerationResult(targetType, after.id(), after.status(),
                includeFlags ? after.pinned() : null,
                includeFlags ? after.featured() : null,
                includeFlags ? after.locked() : null);
    }

    private void deleteTarget(String targetType, Long operatorId, Long targetId, String action, String reason,
                              boolean notify) {
        ModerationTargetHandler handler = registry.of(targetType);
        AdminTargetRef before = handler.adminRef(targetId);
        assertCanModerate(operatorId, before.authorId());
        auditTemplate.execute(operatorId, action, targetType, targetId, reason,
                () -> {
                    handler.delete(targetId);
                    return null;
                },
                notify ? () -> publishContent(operatorId, targetType, before, "删除") : null);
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
