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
import com.stellarloft.governance.dto.BatchItemOutcome;
import com.stellarloft.governance.dto.BatchOperationResponse;
import com.stellarloft.governance.dto.BatchResolveReportRequest;
import com.stellarloft.governance.dto.ReportCreateRequest;
import com.stellarloft.governance.vo.ReportCreatedResponse;
import com.stellarloft.governance.vo.ReportItem;
import com.stellarloft.governance.dto.ResolveReportRequest;
import com.stellarloft.governance.entity.Report;
import com.stellarloft.governance.map.ReportMapper;
import com.stellarloft.governance.support.ReportRateLimiter;
import com.stellarloft.governance.service.ModerationService;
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
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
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
 *
 * <p>治理运营轮次新增收敛语义：受理 / 驳回可选联动——targetAction 目标处置（事务外）+
 * 同目标其余 PENDING 工单短事务批量收敛（FOR UPDATE 按 id 升序加锁防死锁）；
 * 管理员直接处置内容后经 {@link #convergeByTargetModeration} 联动收敛。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReportServiceImpl implements ReportService {

    /** 目标摘要快照长度上限（与 t_report.target_title VARCHAR(200) 对齐） */
    public static final int MAX_TITLE_LENGTH = 200;

    /** 补充说明 / 处理备注长度上限 */
    public static final int MAX_NOTE_LENGTH = 500;

    /** 收敛单批安全上限（lockPendingByTarget 的 LIMIT，超过则循环批次） */
    private static final int CONVERGE_BATCH_SIZE = 1000;

    private final ReportMapper reportMapper;
    private final ModerationTargetRegistry registry;
    private final UserFacade userService;
    private final ReportRateLimiter reportRateLimiter;
    private final AuditRecorder auditRecorder;
    private final ApplicationEventPublisher eventPublisher;
    private final TransactionTemplate transactionTemplate;
    private final ModerationService moderationService;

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

    /**
     * 处理举报（受理 / 驳回），治理运营轮次重构为三段式编排：
     * ① 参数校验（结果枚举 / targetAction 归一）→ ② 事务外前置校验与可选目标处置
     * → ③ 短事务（条件更新 + 同目标收敛 + 审计 + 事件）→ ④ 事务外重读组装返回。
     *
     * <p>可选 targetAction（仅 ACCEPTED 生效）在短事务外先行执行：该路径由
     * {@link ModerationService#applyTargetAction} 承载且不触发联动收敛钩子，
     * 收敛统一由本方法的短事务完成；目标已被他人清理（20004）视为 targetGone
     * 继续受理收敛（审计注明），其余处置失败中断，待审举报保持 PENDING。
     */
    @Override
    public AdminReportItem resolve(Long operatorId, Long reportId, ResolveReportRequest request) {
        // ① 结果与目标处置动作校验
        if (!ReportStatus.isResolveResult(request.result())) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "处理结果只支持 ACCEPTED / REJECTED");
        }
        String targetAction = normalizeTargetAction(request.targetAction());
        if (targetAction != null && !ReportStatus.ACCEPTED.equals(request.result())) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "仅受理（ACCEPTED）时支持目标处置动作");
        }
        // ② 事务外前置校验：assertCanResolve 含 Feign 查询，不得进入本地写事务（PERF-01 口径）
        Report report = requireReport(reportId);
        if (!ReportStatus.PENDING.equals(report.getStatus())) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "该举报已处理");
        }
        assertCanResolve(operatorId, report);
        String note = normalizeNote(request.note());

        // ③ 事务外目标处置（不触发联动收敛钩子，收敛由下方短事务统一做）
        boolean targetGone = false;
        if (targetAction != null) {
            try {
                moderationService.applyTargetAction(operatorId, report.getTargetType(), report.getTargetId(),
                        targetAction, note);
            } catch (BizException e) {
                if (e.getErrorCode() == ErrorCode.NOT_FOUND) {
                    // 目标已被他人清理：允许受理收敛，审计注明（文档 7.4.2 推荐策略）
                    targetGone = true;
                } else {
                    // 处置失败中断，待审举报保持 PENDING
                    throw e;
                }
            }
        }

        boolean converge = request.convergeSameTarget() == null || request.convergeSameTarget();
        // lambda 捕获要求实际最终变量：targetGone 在目标处置分支里可能被改写，这里用一次赋值的别名捕获
        final boolean targetGoneFlag = targetGone;
        ResolveOutcome outcome = transactionTemplate.execute(status ->
                resolveCore(operatorId, report, request.result(), note, converge, targetGoneFlag));
        log.info("举报处理: reportId={}, operatorId={}, result={}, converged={}", reportId, operatorId,
                request.result(), outcome == null ? 0 : outcome.convergedReportIds().size());

        // ④ 事务外重读组装返回（沿用原语义：含举报人 / 被举报作者 / 处理人摘要）
        return assembleAdminItems(List.of(requireReport(reportId))).get(0);
    }

    @Override
    public int convergeByTargetModeration(Long operatorId, String targetType, Long targetId, String reason) {
        Integer converged = transactionTemplate.execute(status -> {
            List<Report> batch;
            int total = 0;
            List<Report> rows = new ArrayList<>();
            do {
                batch = reportMapper.lockPendingByTarget(targetType, targetId, 0L, CONVERGE_BATCH_SIZE);
                if (batch.isEmpty()) {
                    break;
                }
                List<Long> batchIds = batch.stream().map(Report::getId).toList();
                String note = StringUtils.hasText(reason)
                        ? "目标内容已被管理员处置，关联举报自动受理收敛：" + reason
                        : "目标内容已被管理员处置，关联举报自动受理收敛";
                reportMapper.update(null, new LambdaUpdateWrapper<Report>()
                        .in(Report::getId, batchIds)
                        .eq(Report::getStatus, ReportStatus.PENDING)
                        .set(Report::getStatus, ReportStatus.ACCEPTED)
                        .set(Report::getHandledBy, operatorId)
                        .set(Report::getHandledAt, LocalDateTime.now())
                        .set(Report::getHandleNote, truncateNote(note)));
                rows.addAll(batch);
                total += batch.size();
            } while (batch.size() == CONVERGE_BATCH_SIZE);
            if (total > 0) {
                auditRecorder.record(operatorId, ModerationAction.REPORT_AUTO_CONVERGE, targetType, targetId,
                        "目标内容已被管理员处置，自动受理收敛关联举报 count=" + total);
                for (Report row : rows) {
                    eventPublisher.publishEvent(new ReportResolvedEvent(row.getId(), row.getReporterId(),
                            operatorId, true, row.getTargetTitle()));
                }
            }
            return total;
        });
        return converged == null ? 0 : converged;
    }

    @Override
    public BatchOperationResponse batchResolve(Long operatorId, BatchResolveReportRequest request) {
        if (!ReportStatus.isResolveResult(request.result())) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "处理结果只支持 ACCEPTED / REJECTED");
        }
        String note = normalizeNote(request.note());
        boolean converge = request.convergeSameTarget() == null || request.convergeSameTarget();
        List<Long> ids = request.reportIds().stream().filter(Objects::nonNull).distinct().sorted().toList();
        Map<Long, Long> convergedInBatch = new HashMap<>();
        List<BatchItemOutcome> items = new ArrayList<>();
        int succeeded = 0, convergedCount = 0, failed = 0;
        for (Long reportId : ids) {
            Long convergedBy = convergedInBatch.get(reportId);
            if (convergedBy != null) {
                // 批内前序工单的自动收敛已覆盖本项：记 CONVERGED（success=true），不重复写审计与通知
                items.add(BatchItemOutcome.converged("REPORT", reportId, convergedBy));
                convergedCount++;
                continue;
            }
            try {
                Report report = requireReport(reportId);
                if (!ReportStatus.PENDING.equals(report.getStatus())) {
                    items.add(BatchItemOutcome.conflict("REPORT", reportId, ErrorCode.STATE_NOT_ALLOWED.getCode(),
                            "该举报已处理"));
                    failed++;
                    continue;
                }
                // assertCanResolve 含 Feign 调用，必须留在短事务外（PERF-01 口径）
                assertCanResolve(operatorId, report);
                ResolveOutcome outcome = transactionTemplate.execute(status ->
                        resolveCore(operatorId, report, request.result(), note, converge, false));
                if (outcome != null) {
                    outcome.convergedReportIds().forEach(cid -> convergedInBatch.put(cid, reportId));
                }
                items.add(BatchItemOutcome.resolved("REPORT", reportId));
                succeeded++;
            } catch (BizException e) {
                if (e.getErrorCode() == ErrorCode.STATE_NOT_ALLOWED) {
                    items.add(BatchItemOutcome.conflict("REPORT", reportId, e.getErrorCode().getCode(),
                            e.getMessage()));
                } else {
                    items.add(BatchItemOutcome.failed("REPORT", reportId, e.getErrorCode().getCode(),
                            e.getMessage()));
                }
                failed++;
            }
        }
        log.info("批量处理举报: operatorId={}, total={}, succeeded={}, converged={}, failed={}",
                operatorId, ids.size(), succeeded, convergedCount, failed);
        return new BatchOperationResponse(ids.size(), succeeded, convergedCount, failed, items);
    }

    // ===== 内部辅助 =====

    /** 提交时快照：作者 / 摘要 / 父内容 ID */
    private record TargetSnapshot(Long authorId, String title, Long contextId) {
    }

    /** resolveCore 结果：本次事务收敛的同目标工单 ID（批量处理用它把后项标记为 CONVERGED） */
    private record ResolveOutcome(List<Long> convergedReportIds) {
    }

    /**
     * 处理核心（在 {@link #transactionTemplate} 短事务内执行）：
     * 主工单条件更新（仅 PENDING 可处理，并发只有一个赢家）→ converge 时按 id 升序分批
     * 锁定并收敛同目标其余 PENDING 工单 → 同事务写 REPORT_RESOLVE（+REPORT_AUTO_CONVERGE）审计
     * → 逐条发 ReportResolvedEvent（主工单 + 收敛工单，各自 reportId / reporterId）。
     *
     * @param targetGone 目标已被他人清理（审计注明，受理收敛照常进行）
     */
    private ResolveOutcome resolveCore(Long operatorId, Report report, String result, String note,
            boolean converge, boolean targetGone) {
        // 条件更新把「仅 PENDING 可处理」下推到数据库：并发处理只有一个请求能成功，
        // 审计日志与通知也只会在赢家事务里产生。
        int updated = reportMapper.update(null, new LambdaUpdateWrapper<Report>()
                .eq(Report::getId, report.getId())
                .eq(Report::getStatus, ReportStatus.PENDING)
                .set(Report::getStatus, result)
                .set(Report::getHandledBy, operatorId)
                .set(Report::getHandledAt, LocalDateTime.now())
                .set(Report::getHandleNote, note));
        if (updated == 0) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "该举报已处理");
        }

        List<Report> convergedRows = new ArrayList<>();
        if (converge) {
            List<Report> batch;
            do {
                // FOR UPDATE + ORDER BY id ASC：加锁顺序确定，防并发批与单条交叉死锁
                batch = reportMapper.lockPendingByTarget(report.getTargetType(), report.getTargetId(),
                        report.getId(), CONVERGE_BATCH_SIZE);
                if (batch.isEmpty()) {
                    break;
                }
                List<Long> batchIds = batch.stream().map(Report::getId).toList();
                String convergedNote = StringUtils.hasText(note)
                        ? note
                        : "同目标关联举报自动收敛（主工单 #" + report.getId() + "）";
                reportMapper.update(null, new LambdaUpdateWrapper<Report>()
                        .in(Report::getId, batchIds)
                        .eq(Report::getStatus, ReportStatus.PENDING)
                        .set(Report::getStatus, result)
                        .set(Report::getHandledBy, operatorId)
                        .set(Report::getHandledAt, LocalDateTime.now())
                        .set(Report::getHandleNote, truncateNote(convergedNote)));
                convergedRows.addAll(batch);
            } while (batch.size() == CONVERGE_BATCH_SIZE);
        }

        // 审计与状态变更同一事务：写日志失败则处理回滚
        String resolveDetail = (StringUtils.hasText(note) ? note : result)
                + (convergedRows.isEmpty() ? "" : " [converged=" + convergedRows.size() + "]")
                + (targetGone ? "（目标已不存在/已被清理）" : "");
        auditRecorder.record(operatorId, ModerationAction.REPORT_RESOLVE, "REPORT", report.getId(), resolveDetail);
        if (!convergedRows.isEmpty()) {
            auditRecorder.record(operatorId, ModerationAction.REPORT_AUTO_CONVERGE, report.getTargetType(),
                    report.getTargetId(), "同目标关联举报自动收敛 count=" + convergedRows.size()
                            + "（主工单 #" + report.getId() + "）");
        }
        boolean accepted = ReportStatus.ACCEPTED.equals(result);
        eventPublisher.publishEvent(new ReportResolvedEvent(report.getId(), report.getReporterId(), operatorId,
                accepted, report.getTargetTitle()));
        for (Report row : convergedRows) {
            eventPublisher.publishEvent(new ReportResolvedEvent(row.getId(), row.getReporterId(), operatorId,
                    accepted, row.getTargetTitle()));
        }
        return new ResolveOutcome(convergedRows.stream().map(Report::getId).toList());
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
        if (operatorId.equals(report.getReporterId())) {
            throw new BizException(ErrorCode.FORBIDDEN, "不能处理自己提交的举报");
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

    /**
     * targetAction 归一：null / 空白 / NONE → null（不处置）；HIDE / DELETE 合法
     * （大小写不敏感）；其它 → 10001。
     */
    private static String normalizeTargetAction(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        if ("NONE".equals(normalized)) {
            return null;
        }
        if ("HIDE".equals(normalized) || "DELETE".equals(normalized)) {
            return normalized;
        }
        throw new BizException(ErrorCode.VALIDATION_FAILED, "目标处置动作仅支持 NONE / HIDE / DELETE");
    }

    /** 收敛备注兜底截断（≤500，与 t_report.handle_note 对齐）；null 原样返回 */
    private static String truncateNote(String raw) {
        if (raw == null) {
            return null;
        }
        return raw.length() > MAX_NOTE_LENGTH ? raw.substring(0, MAX_NOTE_LENGTH) : raw;
    }
}
