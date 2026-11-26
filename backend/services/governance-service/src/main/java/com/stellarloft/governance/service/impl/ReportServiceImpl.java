package com.stellarloft.governance.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.common.util.TextSnippets;
import com.stellarloft.moderation.api.AuditRecorder;
import com.stellarloft.moderation.api.ModerationAction;
import com.stellarloft.moderation.api.ModerationTargetHandler;
import com.stellarloft.moderation.api.ReportTargetType;
import com.stellarloft.governance.event.ReportResolvedEvent;
import com.stellarloft.governance.converter.ReportConverter;
import com.stellarloft.governance.vo.AdminReportItem;
import com.stellarloft.governance.dto.ReportCreateRequest;
import com.stellarloft.governance.vo.ReportCreatedResponse;
import com.stellarloft.governance.vo.ReportItem;
import com.stellarloft.governance.dto.ResolveReportRequest;
import com.stellarloft.governance.entity.Report;
import com.stellarloft.governance.map.ReportMapper;
import com.stellarloft.governance.support.ReportRateLimiter;
import com.stellarloft.governance.service.ReportService;
import com.stellarloft.governance.domain.service.ModerationTargetRegistry;
import com.stellarloft.governance.domain.service.ReportReason;
import com.stellarloft.governance.domain.service.ReportStatus;
import com.stellarloft.identity.api.UserBrief;
import com.stellarloft.identity.api.UserRole;
import com.stellarloft.governance.client.UserFacade;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * 举报服务实现。
 *
 * <p>目标校验全部经 {@link ModerationTargetRegistry} 委托给所有者 handler，
 * moderation 不注入任何内容业务服务或 Mapper——可见性口径留在内容所属模块。
 *
 * <p>待处理去重两层保证：应用层先查 PENDING，数据库由 V28 虚拟生成列唯一索引 {@code uk_pending_report}
 * 兜底并发，捕获 {@link DuplicateKeyException} 后统一转为 {@code 409 / DUPLICATE_REPORT}（RACE-02）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReportServiceImpl implements ReportService {

    /** 目标摘要快照长度上限（与 t_report.target_title VARCHAR(200) 对齐） */
    public static final int MAX_TITLE_LENGTH = 200;

    /** 补充说明 / 处理备注长度上限 */
    public static final int MAX_NOTE_LENGTH = 500;

    private final ReportMapper reportMapper;
    private final ModerationTargetRegistry registry;
    private final UserFacade userService;
    private final ReportRateLimiter reportRateLimiter;
    private final AuditRecorder auditRecorder;
    private final ApplicationEventPublisher eventPublisher;
    private final TransactionTemplate transactionTemplate;

    @Override
    public ReportCreatedResponse create(Long reporterId, ReportCreateRequest request) {
        String targetType = request.targetType();
        String reason = request.reason();
        if (!ReportTargetType.isValid(targetType)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "举报目标类型不合法");
        }
        if (!ReportReason.isValid(reason)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "举报原因不合法");
        }
        // 前置校验（含跨服务 Feign 查用户与目标快照）全部放在本地写事务外，避免占用 DB 连接（PERF-01）
        // 举报不受禁言限制（只限制内容创作），但封禁账号不能举报
        userService.requireActiveUser(reporterId);
        reportRateLimiter.tryAcquire(reporterId);

        TargetSnapshot snapshot = resolveTarget(targetType, request.targetId(), reporterId);
        if (reporterId.equals(snapshot.authorId())) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "不能举报自己");
        }
        String normalizedDesc = normalizeNote(request.description());

        return transactionTemplate.execute(status -> {
            if (existsPending(reporterId, targetType, request.targetId())) {
                throw new BizException(ErrorCode.DUPLICATE_REPORT);
            }

            Report report = new Report();
            report.setReporterId(reporterId);
            report.setTargetType(targetType);
            report.setTargetId(request.targetId());
            report.setContextId(snapshot.contextId());
            report.setTargetAuthorId(snapshot.authorId());
            report.setTargetTitle(snapshot.title());
            report.setReason(reason);
            report.setDescription(normalizedDesc);
            report.setStatus(ReportStatus.PENDING);
            try {
                reportMapper.insert(report);
            } catch (DuplicateKeyException e) {
                throw new BizException(ErrorCode.DUPLICATE_REPORT);
            }
            log.info("举报提交: reportId={}, reporterId={}, targetType={}, targetId={}",
                    report.getId(), reporterId, targetType, request.targetId());
            // 重新读取以拿到数据库维护的 created_at
            Report saved = requireReport(report.getId());
            return ReportConverter.toCreated(saved);
        });
    }

    @Override
    public PageResult<ReportItem> pageMine(Long reporterId, int page, int pageSize) {
        LambdaQueryWrapper<Report> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Report::getReporterId, reporterId);
        wrapper.orderByDesc(Report::getCreatedAt).orderByDesc(Report::getId);
        Page<Report> result = reportMapper.selectPage(new Page<>(page, pageSize), wrapper);
        List<ReportItem> items = result.getRecords().stream().map(ReportServiceImpl::toItem).toList();
        return new PageResult<>(items, (int) result.getTotal(), (int) result.getCurrent(), (int) result.getSize());
    }

    @Override
    public PageResult<AdminReportItem> adminPage(String status, String targetType, int page, int pageSize) {
        LambdaQueryWrapper<Report> wrapper = new LambdaQueryWrapper<>();
        String effectiveStatus = StringUtils.hasText(status) ? status : ReportStatus.PENDING;
        if (!ReportStatus.ALL.equals(effectiveStatus)) {
            wrapper.eq(Report::getStatus, effectiveStatus);
        }
        if (StringUtils.hasText(targetType)) {
            wrapper.eq(Report::getTargetType, targetType);
        }
        // 先到先审：升序
        wrapper.orderByAsc(Report::getCreatedAt).orderByAsc(Report::getId);
        Page<Report> result = reportMapper.selectPage(new Page<>(page, pageSize), wrapper);
        return new PageResult<>(assembleAdminItems(result.getRecords()), (int) result.getTotal(),
                (int) result.getCurrent(), (int) result.getSize());
    }

    @Override
    public AdminReportItem getAdminItem(Long reportId) {
        return assembleAdminItems(List.of(requireReport(reportId))).get(0);
    }

    @Override
    @Transactional
    public AdminReportItem resolve(Long operatorId, Long reportId, ResolveReportRequest request) {
        if (!ReportStatus.isResolveResult(request.result())) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "处理结果只支持 ACCEPTED / REJECTED");
        }
        Report report = requireReport(reportId);
        if (!ReportStatus.PENDING.equals(report.getStatus())) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "该举报已处理");
        }
        assertCanResolve(operatorId, report);
        String note = normalizeNote(request.note());
        // 条件更新把「仅 PENDING 可处理」下推到数据库：并发处理只有一个请求能成功，
        // 审计日志与通知也只会在赢家事务里产生。
        int updated = reportMapper.update(null, new LambdaUpdateWrapper<Report>()
                .eq(Report::getId, reportId)
                .eq(Report::getStatus, ReportStatus.PENDING)
                .set(Report::getStatus, request.result())
                .set(Report::getHandledBy, operatorId)
                .set(Report::getHandledAt, LocalDateTime.now())
                .set(Report::getHandleNote, note));
        if (updated == 0) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "该举报已处理");
        }

        // 审计与状态变更同一事务：写日志失败则处理回滚
        auditRecorder.record(operatorId, ModerationAction.REPORT_RESOLVE, "REPORT", reportId,
                StringUtils.hasText(note) ? note : request.result());
        // 处理举报不自动处置内容：处置是独立动作，避免误删
        eventPublisher.publishEvent(new ReportResolvedEvent(reportId, report.getReporterId(), operatorId,
                ReportStatus.ACCEPTED.equals(request.result()), report.getTargetTitle()));

        log.info("举报处理: reportId={}, operatorId={}, result={}", reportId, operatorId, request.result());
        return assembleAdminItems(List.of(requireReport(reportId))).get(0);
    }

    // ===== 内部辅助 =====

    /** 提交时快照：作者 / 摘要 / 父内容 ID */
    private record TargetSnapshot(Long authorId, String title, Long contextId) {
    }

    /**
     * 按类型取目标快照。MESSAGE 截断保留在 moderation 侧（80 字），其余 200 字截断。
     */
    private TargetSnapshot resolveTarget(String targetType, Long targetId, Long reporterId) {
        ModerationTargetHandler.TargetSnapshot raw = registry.of(targetType).snapshot(targetId, reporterId);
        int limit = ReportTargetType.MESSAGE.equals(targetType)
                ? TextSnippets.REPORT_SNIPPET_LENGTH
                : MAX_TITLE_LENGTH;
        String snippet = TextSnippets.of(raw.title(), limit);
        return new TargetSnapshot(raw.authorId(), snippet.isEmpty() ? null : snippet, raw.contextId());
    }

    /** 同一用户对同一目标是否已有待处理举报 */
    private boolean existsPending(Long reporterId, String targetType, Long targetId) {
        return reportMapper.selectCount(new LambdaQueryWrapper<Report>()
                .eq(Report::getReporterId, reporterId)
                .eq(Report::getTargetType, targetType)
                .eq(Report::getTargetId, targetId)
                .eq(Report::getStatus, ReportStatus.PENDING)) > 0;
    }

    private Report requireReport(Long reportId) {
        return Optional.ofNullable(reportMapper.selectById(reportId))
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "举报不存在"));
    }

    /**
     * 举报处理也遵守治理角色层级：操作者必须 ACTIVE 且为 MODERATOR/ADMIN；
     * 不能处理针对自己的举报；MODERATOR 只能处理普通用户作为作者的举报。
     */
    private void assertCanResolve(Long operatorId, Report report) {
        UserBrief operator = userService.requireActiveUser(operatorId);
        if (operator == null) {
            throw new BizException(ErrorCode.FORBIDDEN, "无权限处理举报");
        }
        boolean admin = UserRole.ADMIN.equals(operator.role());
        if (!admin && !UserRole.MODERATOR.equals(operator.role())) {
            throw new BizException(ErrorCode.FORBIDDEN, "无权限处理举报");
        }
        Long authorId = report.getTargetAuthorId();
        if (authorId == null) {
            return;
        }
        if (operatorId.equals(authorId)) {
            throw new BizException(ErrorCode.FORBIDDEN, "不能处理针对自己的举报");
        }
        if (admin) {
            return;
        }
        String authorRole;
        try {
            authorRole = userService.roleOf(authorId);
        } catch (BizException e) {
            if (e.getErrorCode() == ErrorCode.NOT_FOUND) {
                // 作者已注销：允许处理历史举报，与内容孤儿清理口径一致。
                return;
            }
            throw e;
        }
        if (!UserRole.USER.equals(authorRole)) {
            throw new BizException(ErrorCode.FORBIDDEN, "版主只能处理普通用户相关举报");
        }
    }

    /** 批量组装后台项：举报人 / 被举报作者 / 处理人一次查回（禁止 N+1） */
    private List<AdminReportItem> assembleAdminItems(List<Report> reports) {
        if (reports.isEmpty()) {
            return List.of();
        }
        Set<Long> userIds = new LinkedHashSet<>();
        reports.forEach(report -> {
            userIds.add(report.getReporterId());
            if (report.getTargetAuthorId() != null) {
                userIds.add(report.getTargetAuthorId());
            }
            if (report.getHandledBy() != null) {
                userIds.add(report.getHandledBy());
            }
        });
        Map<Long, UserBrief> briefs = userService.findBriefs(userIds.stream().filter(Objects::nonNull).toList());
        return reports.stream().map(report -> toAdminItem(report, briefs)).toList();
    }

    private static AdminReportItem toAdminItem(Report report, Map<Long, UserBrief> briefs) {
        return ReportConverter.toAdminItem(report, briefs);
    }

    private static ReportItem toItem(Report report) {
        return ReportConverter.toItem(report);
    }

    /** trim 后为空存 null；超长截断到 500（DTO 已校验，这里兜底） */
    private static String normalizeNote(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        String trimmed = raw.trim();
        return trimmed.length() > MAX_NOTE_LENGTH ? trimmed.substring(0, MAX_NOTE_LENGTH) : trimmed;
    }
}
