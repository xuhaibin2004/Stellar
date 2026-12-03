package com.stellarloft.governance.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.common.util.TextSnippets;
import com.stellarloft.governance.client.UserFacade;
import com.stellarloft.governance.converter.AppealConverter;
import com.stellarloft.governance.domain.service.AppealRestorer;
import com.stellarloft.governance.domain.service.AppealStatus;
import com.stellarloft.governance.domain.service.AppealType;
import com.stellarloft.governance.domain.service.ModerationTargetRegistry;
import com.stellarloft.governance.domain.service.RestorationStatus;
import com.stellarloft.governance.dto.AppealCreateRequest;
import com.stellarloft.governance.dto.BanAppealCreateRequest;
import com.stellarloft.governance.dto.BanAppealStatusRequest;
import com.stellarloft.governance.dto.ResolveAppealRequest;
import com.stellarloft.governance.entity.Appeal;
import com.stellarloft.governance.entity.ModerationLog;
import com.stellarloft.governance.event.AppealResolvedEvent;
import com.stellarloft.governance.map.AppealMapper;
import com.stellarloft.governance.map.ModerationLogMapper;
import com.stellarloft.governance.service.AppealService;
import com.stellarloft.governance.service.ModerationAuditTemplate;
import com.stellarloft.governance.support.AppealRateLimiter;
import com.stellarloft.governance.vo.AdminAppealDetailResponse;
import com.stellarloft.governance.vo.AdminAppealItem;
import com.stellarloft.governance.vo.AppealCountsResponse;
import com.stellarloft.governance.vo.AppealCreatedResponse;
import com.stellarloft.governance.vo.AppealDetailResponse;
import com.stellarloft.governance.vo.AppealItem;
import com.stellarloft.identity.api.BannedAccountSnapshot;
import com.stellarloft.identity.api.BannedAccountVerifyRequest;
import com.stellarloft.identity.api.UserBrief;
import com.stellarloft.identity.api.UserPunishmentSnapshot;
import com.stellarloft.identity.api.UserRole;
import com.stellarloft.moderation.api.AuditRecorder;
import com.stellarloft.moderation.api.ModerationAction;
import com.stellarloft.moderation.api.ModerationTargetHandler;
import com.stellarloft.moderation.api.ModerationTargetType;
import com.stellarloft.moderation.api.ReportTargetType;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 申诉服务实现。
 *
 * <p>三段式事务边界（与 {@code ReportServiceImpl} 同口径）：
 * <ol>
 *   <li><b>事务外</b>：参数校验 + 全部 Feign 调用（用户状态 / 目标快照 / 凭证核验）+ 频控；</li>
 *   <li><b>短事务</b>：仅条件更新（CAS）+ 审计 + Outbox 事件；</li>
 *   <li><b>事务外</b>：远端联动恢复（{@link AppealRestorer}），失败回退 PENDING。</li>
 * </ol>
 *
 * <p>并发防重两层：应用层 30 天次数上限 + 数据库唯一键 {@code uk_appeal_active_guard}
 * （在途 {@code pending_guard=1}，终态 {@code NULL}）；捕获 {@link DuplicateKeyException}
 * 统一转 {@code 409/20005}（不复用举报专用的 {@code 20006} 文案）。
 */
@Slf4j
@Service
public class AppealServiceImpl implements AppealService {

    /** 目标摘要快照长度上限（t_appeal.target_title VARCHAR(200)，留 1 字符给省略号） */
    private static final int MAX_TITLE_LENGTH = 199;

    /** 审理备注长度上限（t_appeal.handle_note VARCHAR(255)） */
    private static final int MAX_NOTE_LENGTH = 255;

    /** 原处罚原因快照长度上限（t_appeal.origin_reason VARCHAR(255)） */
    private static final int MAX_ORIGIN_REASON_LENGTH = 255;

    /** 申诉理由长度下限 / 上限 */
    private static final int MIN_REASON_LENGTH = 10;

    private static final int MAX_REASON_LENGTH = 1000;

    /** 单条举证链接长度上限（防御性，站内路径不应这么长） */
    private static final int MAX_EVIDENCE_URL_LENGTH = 512;

    /** 30 天频次窗口 */
    private static final int ATTEMPT_WINDOW_DAYS = 30;

    /** 封禁申诉进度一次最多返回 5 条 */
    private static final int BAN_STATUS_LIMIT = 5;

    /** 用户态：正常 */
    private static final String USER_STATUS_ACTIVE = "ACTIVE";

    /** 用户态：封禁中 */
    private static final String USER_STATUS_BANNED = "BANNED";

    /** 审理结论 */
    private static final String DECISION_APPROVE = "APPROVE";

    private static final String DECISION_REJECT = "REJECT";

    /** 原处置人复核标记（ADMIN 豁免回避时写入审计 detail） */
    private static final String ORIGINAL_OPERATOR_MARK = "[原处置人复核]";

    private final AppealMapper appealMapper;
    private final ModerationLogMapper moderationLogMapper;
    private final ModerationTargetRegistry registry;
    private final UserFacade userService;
    private final AppealRateLimiter appealRateLimiter;
    private final AppealRestorer appealRestorer;
    private final AuditRecorder auditRecorder;
    private final ModerationAuditTemplate auditTemplate;
    private final ApplicationEventPublisher eventPublisher;
    private final TransactionTemplate transactionTemplate;
    private final ObjectMapper objectMapper;
    private final int maxAttemptsPerTarget;
    private final int maxEvidenceUrls;

    @Autowired
    public AppealServiceImpl(AppealMapper appealMapper,
                             ModerationLogMapper moderationLogMapper,
                             ModerationTargetRegistry registry,
                             UserFacade userService,
                             AppealRateLimiter appealRateLimiter,
                             AppealRestorer appealRestorer,
                             AuditRecorder auditRecorder,
                             ModerationAuditTemplate auditTemplate,
                             ApplicationEventPublisher eventPublisher,
                             TransactionTemplate transactionTemplate,
                             ObjectMapper objectMapper,
                             @Value("${stellar.governance.appeal.max-attempts-per-target:2}") int maxAttemptsPerTarget,
                             @Value("${stellar.governance.appeal.max-evidence-urls:5}") int maxEvidenceUrls) {
        this.appealMapper = appealMapper;
        this.moderationLogMapper = moderationLogMapper;
        this.registry = registry;
        this.userService = userService;
        this.appealRateLimiter = appealRateLimiter;
        this.appealRestorer = appealRestorer;
        this.auditRecorder = auditRecorder;
        this.auditTemplate = auditTemplate;
        this.eventPublisher = eventPublisher;
        this.transactionTemplate = transactionTemplate;
        this.objectMapper = objectMapper;
        this.maxAttemptsPerTarget = maxAttemptsPerTarget;
        this.maxEvidenceUrls = maxEvidenceUrls;
    }

    /** 单测装配：配置项取默认值（30 天 2 次 / 举证最多 5 条） */
    public AppealServiceImpl(AppealMapper appealMapper,
                             ModerationLogMapper moderationLogMapper,
                             ModerationTargetRegistry registry,
                             UserFacade userService,
                             AppealRateLimiter appealRateLimiter,
                             AppealRestorer appealRestorer,
                             AuditRecorder auditRecorder,
                             ModerationAuditTemplate auditTemplate,
                             ApplicationEventPublisher eventPublisher,
                             TransactionTemplate transactionTemplate,
                             ObjectMapper objectMapper) {
        this(appealMapper, moderationLogMapper, registry, userService, appealRateLimiter, appealRestorer,
                auditRecorder, auditTemplate, eventPublisher, transactionTemplate, objectMapper, 2, 5);
    }

    // ==================================================================
    // 提交
    // ==================================================================

    @Override
    public AppealCreatedResponse create(Long applicantId, AppealCreateRequest request) {
        String appealType = trimToNull(request.appealType());
        String targetType = trimToNull(request.targetType());
        validateTypePair(appealType, targetType);
        if (AppealType.USER_BAN.equals(appealType)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "封禁申诉请使用无登录态入口提交");
        }
        String reason = normalizeReason(request.reason());
        String evidence = normalizeEvidence(request.evidenceUrls());
        Long targetId = request.targetId();
        if (AppealType.isAccountType(appealType) && !applicantId.equals(targetId)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "账号类申诉的目标必须是本人");
        }

        // ===== 事务外：用户态 / 频控 / 目标态校验（全部 Feign，绝不进本地写事务）=====
        userService.requireActiveUser(applicantId);
        appealRateLimiter.tryAcquire(applicantId);

        String targetTitle;
        Long contextId = null;
        ModerationLog origin;
        if (AppealType.USER_MUTE.equals(appealType)) {
            UserPunishmentSnapshot snapshot = userService.punishmentStatus(applicantId);
            assertMuted(snapshot);
            targetTitle = titleOf(snapshot.punishReason(), "账号处罚");
            origin = findOrigin(appealType, targetType, targetId);
        } else if (AppealType.CONTENT_DELETE.equals(appealType)) {
            // 删除类：强校验删除日志 + 删除人，并复用这条日志作为 origin 快照（只查一次）
            origin = requireDeletionLog(appealType, targetType, targetId, applicantId);
            targetTitle = "（已删除内容 #" + targetId + "）";
        } else {
            ModerationTargetHandler.AdminTargetRef ref = requireOwnedTarget(appealType, targetType, targetId,
                    applicantId);
            targetTitle = titleOf(ref.title(), "内容 #" + targetId);
            contextId = contextIdOf(ref);
            origin = findOrigin(appealType, targetType, targetId);
        }

        assertAttemptLimit(applicantId, appealType, targetType, targetId);

        Appeal appeal = newAppeal(applicantId, appealType, targetType, targetId, contextId, targetTitle,
                reason, evidence, origin);
        Long appealId = insertPending(appeal);
        log.info("申诉提交: appealId={}, applicantId={}, appealType={}, targetType={}, targetId={}",
                appealId, applicantId, appealType, targetType, targetId);
        // 事务外重读拿数据库维护的 created_at（与 ReportServiceImpl.create 同口径）
        return AppealConverter.toCreated(requireAppeal(appealId));
    }

    @Override
    public AppealCreatedResponse createBanAppeal(String clientIp, String userAgent,
                                                 BanAppealCreateRequest request) {
        String reason = normalizeReason(request.reason());
        String evidence = normalizeEvidence(request.evidenceUrls());
        BannedAccountSnapshot snapshot = userService.verifyBannedCredentials(
                new BannedAccountVerifyRequest(request.account(), request.password(), clientIp, userAgent));
        if (snapshot == null || snapshot.userId() == null) {
            throw new BizException(ErrorCode.INTERNAL_ERROR, "身份服务未返回账号信息，请稍后重试");
        }
        Long applicantId = snapshot.userId();
        // identity 已做三维度限流；这里再限一层，防「凭证正确后反复成功提交」
        appealRateLimiter.tryAcquire(applicantId);
        assertAttemptLimit(applicantId, AppealType.USER_BAN, ReportTargetType.USER, applicantId);

        ModerationLog origin = findOrigin(AppealType.USER_BAN, ReportTargetType.USER, applicantId);
        Appeal appeal = newAppeal(applicantId, AppealType.USER_BAN, ReportTargetType.USER, applicantId, null,
                titleOf(snapshot.punishReason(), "账号处罚"), reason, evidence, origin);
        Long appealId = insertPending(appeal);
        log.info("封禁申诉提交: appealId={}, applicantId={}", appealId, applicantId);
        return AppealConverter.toCreated(requireAppeal(appealId));
    }

    @Override
    public List<AppealItem> listBanAppeals(String clientIp, String userAgent, BanAppealStatusRequest request) {
        BannedAccountSnapshot snapshot = userService.verifyBannedCredentials(
                new BannedAccountVerifyRequest(request.account(), request.password(), clientIp, userAgent));
        if (snapshot == null || snapshot.userId() == null) {
            throw new BizException(ErrorCode.INTERNAL_ERROR, "身份服务未返回账号信息，请稍后重试");
        }
        LambdaQueryWrapper<Appeal> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Appeal::getApplicantId, snapshot.userId());
        wrapper.eq(Appeal::getAppealType, AppealType.USER_BAN);
        wrapper.orderByDesc(Appeal::getCreatedAt).orderByDesc(Appeal::getId);
        // 用分页插件取前 5 条（不写方言 LIMIT，MySQL / H2 一致）
        Page<Appeal> page = appealMapper.selectPage(new Page<>(1, BAN_STATUS_LIMIT), wrapper);
        return page.getRecords().stream()
                .map(appeal -> AppealConverter.toItem(appeal, parseEvidence(appeal.getEvidenceUrls())))
                .toList();
    }

    // ==================================================================
    // 用户侧查询 / 撤回
    // ==================================================================

    @Override
    public PageResult<AppealItem> pageMine(Long applicantId, String status, String appealType,
                                           int page, int pageSize) {
        LambdaQueryWrapper<Appeal> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Appeal::getApplicantId, applicantId);
        if (StringUtils.hasText(status) && !AppealStatus.ALL.equals(status)) {
            wrapper.eq(Appeal::getStatus, status);
        }
        if (StringUtils.hasText(appealType)) {
            wrapper.eq(Appeal::getAppealType, appealType);
        }
        wrapper.orderByDesc(Appeal::getCreatedAt).orderByDesc(Appeal::getId);
        Page<Appeal> result = appealMapper.selectPage(new Page<>(page, pageSize), wrapper);
        List<AppealItem> items = result.getRecords().stream()
                .map(appeal -> AppealConverter.toItem(appeal, parseEvidence(appeal.getEvidenceUrls())))
                .toList();
        return new PageResult<>(items, (int) result.getTotal(), (int) result.getCurrent(), (int) result.getSize());
    }

    @Override
    public AppealDetailResponse getMine(Long applicantId, Long appealId) {
        Appeal appeal = requireAppeal(appealId);
        if (!applicantId.equals(appeal.getApplicantId())) {
            // 非本人一律 404：不区分「不存在」与「不是你的」，防 ID 遍历探测
            throw new BizException(ErrorCode.NOT_FOUND, "申诉不存在");
        }
        return AppealConverter.toDetail(appeal, parseEvidence(appeal.getEvidenceUrls()));
    }

    @Override
    public AppealItem withdraw(Long applicantId, Long appealId) {
        Appeal appeal = requireAppeal(appealId);
        if (!applicantId.equals(appeal.getApplicantId())) {
            throw new BizException(ErrorCode.NOT_FOUND, "申诉不存在");
        }
        LocalDateTime now = LocalDateTime.now();
        Integer updated = transactionTemplate.execute(status ->
                appealMapper.withdraw(appealId, applicantId, "用户主动撤回", now));
        if (updated == null || updated == 0) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "仅待处理的申诉可以撤回");
        }
        Appeal reloaded = requireAppeal(appealId);
        return AppealConverter.toItem(reloaded, parseEvidence(reloaded.getEvidenceUrls()));
    }

    // ==================================================================
    // 管理端
    // ==================================================================

    @Override
    public AppealCountsResponse counts() {
        int total = countByType(null);
        Map<String, Integer> byType = new LinkedHashMap<>();
        for (String type : AppealType.ALL) {
            byType.put(type, countByType(type));
        }
        return new AppealCountsResponse(total, byType);
    }

    @Override
    public PageResult<AdminAppealItem> adminPage(String status, String appealType, String targetType,
                                                 Long applicantId, int page, int pageSize) {
        LambdaQueryWrapper<Appeal> wrapper = new LambdaQueryWrapper<>();
        String effectiveStatus = StringUtils.hasText(status) ? status : AppealStatus.PENDING;
        if (!AppealStatus.ALL.equals(effectiveStatus)) {
            wrapper.eq(Appeal::getStatus, effectiveStatus);
        }
        if (StringUtils.hasText(appealType)) {
            wrapper.eq(Appeal::getAppealType, appealType);
        }
        if (StringUtils.hasText(targetType)) {
            wrapper.eq(Appeal::getTargetType, targetType);
        }
        if (applicantId != null) {
            wrapper.eq(Appeal::getApplicantId, applicantId);
        }
        // 先到先审：升序
        wrapper.orderByAsc(Appeal::getCreatedAt).orderByAsc(Appeal::getId);
        Page<Appeal> result = appealMapper.selectPage(new Page<>(page, pageSize), wrapper);
        return new PageResult<>(assembleAdminItems(result.getRecords()), (int) result.getTotal(),
                (int) result.getCurrent(), (int) result.getSize());
    }

    @Override
    public AdminAppealDetailResponse getAdminItem(Long appealId) {
        Appeal appeal = requireAppeal(appealId);
        // 申诉人与审理人一次查回（禁止 N+1；审理人可能为空）
        Set<Long> userIds = new LinkedHashSet<>();
        userIds.add(appeal.getApplicantId());
        if (appeal.getHandledBy() != null) {
            userIds.add(appeal.getHandledBy());
        }
        Map<Long, UserBrief> briefs = userService.findBriefs(userIds.stream().filter(Objects::nonNull).toList());
        TargetCheck check = checkTarget(appeal);
        return AppealConverter.toAdminDetail(appeal, briefs, parseEvidence(appeal.getEvidenceUrls()),
                check.ownershipVerified(), check.targetGone());
    }

    @Override
    public AdminAppealItem resolve(Long operatorId, Long appealId, ResolveAppealRequest request) {
        String decision = normalizeDecision(request.decision());
        Appeal appeal = requireAppeal(appealId);
        // 权限与回避全部在事务外（含 Feign 查询）
        boolean originalOperator = assertCanResolve(operatorId, appeal);
        String note = normalizeNote(request.handleNote(), decision);
        if (DECISION_REJECT.equals(decision)) {
            return resolveReject(operatorId, appeal, note, originalOperator);
        }
        return resolveApprove(operatorId, appeal, note, originalOperator);
    }

    @Override
    public int purgeUserPendingAppeals(Long userId) {
        if (userId == null) {
            return 0;
        }
        Integer affected = transactionTemplate.execute(status -> appealMapper.purgePendingByUser(userId,
                "账号注销，申诉自动关闭", LocalDateTime.now()));
        int count = affected == null ? 0 : affected;
        if (count > 0) {
            log.info("注销收敛在途申诉: userId={}, count={}", userId, count);
        }
        return count;
    }

    // ==================================================================
    // 审理：驳回（单步 CAS）
    // ==================================================================

    private AdminAppealItem resolveReject(Long operatorId, Appeal appeal, String note, boolean originalOperator) {
        LocalDateTime now = LocalDateTime.now();
        transactionTemplate.executeWithoutResult(status -> {
            int updated = appealMapper.markRejected(appeal.getId(), operatorId, note, now);
            if (updated == 0) {
                throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "该申诉已处理");
            }
            auditRecorder.record(operatorId, ModerationAction.APPEAL_REJECT, ModerationTargetType.APPEAL,
                    appeal.getId(),
                    buildDetail(appeal, false, RestorationStatus.NONE, note, originalOperator));
            eventPublisher.publishEvent(toEvent(appeal, operatorId, false, note, RestorationStatus.NONE));
        });
        log.info("申诉驳回: appealId={}, operatorId={}", appeal.getId(), operatorId);
        return assembleAdminItems(List.of(requireAppeal(appeal.getId()))).get(0);
    }

    // ==================================================================
    // 审理：通过（CAS 抢占 → 事务外远端联动 → 终态短事务）
    // ==================================================================

    /**
     * 通过分支的三段式编排（{@link ModerationAuditTemplate}）：
     * <ol>
     *   <li>短事务 1：写 PENDING 审计；</li>
     *   <li>事务外：CAS 抢占 PENDING→PROCESSING（独立短事务）+ 远端联动恢复；</li>
     *   <li>短事务 3：审计 PENDING→SUCCESS（带最终 detail）+ markApproved + Outbox 事件。</li>
     * </ol>
     *
     * <p>{@code afterSuccess} 是 {@code Runnable}，拿不到 {@code remoteAction} 的返回值，
     * 因此用 {@link AtomicReference} 承接 {@code restorationStatus}——
     * 不这么做 {@code restoration_status} 会恒为 null。
     */
    private AdminAppealItem resolveApprove(Long operatorId, Appeal appeal, String note, boolean originalOperator) {
        AtomicReference<String> restorationHolder = new AtomicReference<>(RestorationStatus.NONE);
        // CAS 是否已抢占成功。只用于异常分类：抢占失败时工单属于别人的状态，绝不能回退；
        // 一旦抢占成功（PROCESSING）且未落到终态，任何异常都必须回退，否则只能等 5 分钟僵尸回收。
        AtomicBoolean claimed = new AtomicBoolean(false);
        String pendingDetail = "申诉通过处理中：" + describe(appeal);
        try {
            auditTemplate.execute(
                    operatorId,
                    ModerationAction.APPEAL_APPROVE,
                    ModerationTargetType.APPEAL,
                    appeal.getId(),
                    pendingDetail,
                    (String restoration) -> buildDetail(appeal, true, restoration, note, originalOperator),
                    () -> {
                        // 独立短事务 CAS 抢占：抢占后立刻提交，远端联动期间不持有任何行锁
                        claimForProcessing(appeal.getId(), operatorId);
                        claimed.set(true);
                        String restoration = appealRestorer.restore(operatorId, appeal);
                        restorationHolder.set(restoration == null ? RestorationStatus.NONE : restoration);
                        return restorationHolder.get();
                    },
                    () -> {
                        String restoration = restorationHolder.get();
                        LocalDateTime now = LocalDateTime.now();
                        int updated = appealMapper.markApproved(appeal.getId(), operatorId, note, restoration, now);
                        if (updated == 0) {
                            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "申诉状态已变化，请刷新后重试");
                        }
                        eventPublisher.publishEvent(toEvent(appeal, operatorId, true, note, restoration));
                    });
        } catch (BizException e) {
            if (!claimed.get()) {
                // CAS 抢占 0 行：并发冲突不是远端故障，原样 409，不回退也不改写状态
                throw e;
            }
            rollbackToPending(appeal.getId());
            log.warn("申诉联动恢复被拒绝，已退回待审: appealId={}, err={}", appeal.getId(), e.getMessage());
            if (e.getErrorCode() == ErrorCode.STATE_NOT_ALLOWED) {
                // 远端业务拒绝（板块停用 / 父问题未发布 / 目标状态漂移等）：
                // 抢占已成功，必须回退，否则管理员既不能重试也不能改判驳回
                throw new BizException(ErrorCode.STATE_NOT_ALLOWED,
                        "联动恢复未完成，申诉已退回待审：" + e.getMessage());
            }
            throw new BizException(ErrorCode.INTERNAL_ERROR, "联动恢复失败，申诉已退回待审，请稍后重试");
        } catch (RuntimeException e) {
            // 0 行回退无害；无条件回退可覆盖「claim 成功但 claimed 尚未置位」的极小窗口
            rollbackToPending(appeal.getId());
            log.warn("申诉联动恢复异常，已退回待审: appealId={}, err={}", appeal.getId(), e.toString());
            throw new BizException(ErrorCode.INTERNAL_ERROR, "联动恢复失败，申诉已退回待审，请稍后重试");
        }
        log.info("申诉通过: appealId={}, operatorId={}, restoration={}",
                appeal.getId(), operatorId, restorationHolder.get());
        return assembleAdminItems(List.of(requireAppeal(appeal.getId()))).get(0);
    }

    /** CAS 抢占：PENDING → PROCESSING，独立短事务，0 行即并发失败 */
    private void claimForProcessing(Long appealId, Long operatorId) {
        Integer updated = transactionTemplate.execute(status ->
                appealMapper.claimForProcessing(appealId, operatorId, LocalDateTime.now()));
        if (updated == null || updated == 0) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "该申诉已被其他管理员接管或已处理");
        }
    }

    /** 远端失败回退：PROCESSING → PENDING（pending_guard 保持 1，仍在途占唯一键） */
    private void rollbackToPending(Long appealId) {
        try {
            transactionTemplate.executeWithoutResult(status ->
                    appealMapper.rollbackToPending(appealId, LocalDateTime.now()));
        } catch (RuntimeException e) {
            // 回退本身失败不覆盖原始异常：工单可能已被别的管理员推进到终态，交给僵尸回收 / 人工核对
            log.error("申诉回退 PENDING 失败（需人工核对）: appealId={}, err={}", appealId, e.toString());
        }
    }

    // ==================================================================
    // 权限与回避
    // ==================================================================

    /**
     * 审理权限（镜像 {@code ModerationServiceImpl.requireGoverningOperator} + 规格书 §5.3）：
     * <ul>
     *   <li>操作者必须 ACTIVE 且为 MODERATOR / ADMIN；</li>
     *   <li>禁止自审；</li>
     *   <li>{@code USER_BAN} 仅 ADMIN；</li>
     *   <li>MODERATOR 只能审理普通用户的申诉（申诉人已注销时放行）；</li>
     *   <li>原处置人回避：MODERATOR 强制拒绝，ADMIN 豁免（单管理员站点否则死锁），
     *       豁免时审计 detail 标 {@code [原处置人复核]}。</li>
     * </ul>
     *
     * @return 当前操作人是否即原处置人（供审计 detail 标注）
     */
    private boolean assertCanResolve(Long operatorId, Appeal appeal) {
        UserBrief operator;
        try {
            operator = userService.requireActiveUser(operatorId);
        } catch (BizException e) {
            if (e.getErrorCode() == ErrorCode.NOT_FOUND) {
                throw new BizException(ErrorCode.FORBIDDEN, "无权限审理申诉");
            }
            throw e;
        }
        if (operator == null) {
            throw new BizException(ErrorCode.FORBIDDEN, "无权限审理申诉");
        }
        boolean admin = UserRole.ADMIN.equals(operator.role());
        if (!admin && !UserRole.MODERATOR.equals(operator.role())) {
            throw new BizException(ErrorCode.FORBIDDEN, "无权限审理申诉");
        }
        if (operatorId.equals(appeal.getApplicantId())) {
            throw new BizException(ErrorCode.FORBIDDEN, "不能审理自己的申诉");
        }
        if (AppealType.adminOnly(appeal.getAppealType()) && !admin) {
            throw new BizException(ErrorCode.FORBIDDEN, "封禁申诉仅管理员可审理");
        }
        if (!admin) {
            String applicantRole;
            try {
                applicantRole = userService.roleOf(appeal.getApplicantId());
            } catch (BizException e) {
                if (e.getErrorCode() == ErrorCode.NOT_FOUND) {
                    // 申诉人已注销：允许审理历史申诉，与举报处理口径一致
                    applicantRole = null;
                } else {
                    throw e;
                }
            }
            if (applicantRole != null && !UserRole.USER.equals(applicantRole)) {
                throw new BizException(ErrorCode.FORBIDDEN, "版主只能审理普通用户的申诉");
            }
        }
        boolean originalOperator = appeal.getOriginOperatorId() != null
                && appeal.getOriginOperatorId().equals(operatorId);
        if (originalOperator && !admin) {
            throw new BizException(ErrorCode.FORBIDDEN, "不能审理由你本人处置的申诉");
        }
        return originalOperator;
    }

    // ==================================================================
    // 提交前置校验
    // ==================================================================

    private void validateTypePair(String appealType, String targetType) {
        if (!AppealType.isValid(appealType)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "申诉类型不合法");
        }
        if (!ModerationTargetType.isValid(targetType)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "目标类型不合法");
        }
        if (!AppealType.allowsTargetType(appealType, targetType)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED,
                    "该申诉类型不支持此目标类型：" + appealType + " × " + targetType);
        }
    }

    /** USER_MUTE：必须处于 ACTIVE 且禁言未到期 */
    private void assertMuted(UserPunishmentSnapshot snapshot) {
        String status = snapshot == null ? null : snapshot.status();
        if (USER_STATUS_BANNED.equals(status)) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "账号处于封禁状态，请使用封禁申诉入口");
        }
        if (!USER_STATUS_ACTIVE.equals(status)) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "当前账号状态不支持提交禁言申诉");
        }
        LocalDateTime mutedUntil = snapshot.mutedUntil();
        if (mutedUntil == null || !mutedUntil.isAfter(LocalDateTime.now())) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "当前账号未处于禁言状态，无需提交禁言申诉");
        }
    }

    /** CONTENT_HIDE / CONTENT_REJECT：目标必须归属本人且处于对应原始治理态 */
    private ModerationTargetHandler.AdminTargetRef requireOwnedTarget(String appealType, String targetType,
                                                                     Long targetId, Long applicantId) {
        ModerationTargetHandler.AdminTargetRef ref = registry.of(targetType).adminRef(targetId);
        if (ref == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "目标内容不存在");
        }
        if (!applicantId.equals(ref.authorId())) {
            throw new BizException(ErrorCode.FORBIDDEN, "只能申诉自己的内容");
        }
        String required = AppealType.requiredTargetStatus(appealType);
        if (required != null && !required.equals(ref.status())) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED,
                    "目标内容当前状态不支持该申诉（需要 " + required + "，实际 " + ref.status() + "）");
        }
        return ref;
    }

    /**
     * CONTENT_DELETE：内容已逻辑删除（{@code adminRef} 必然 404），改用**双因子强校验**：
     * ① {@code t_moderation_log} 必须存在成功删除记录，且删除人不是本人（防对自删刷申诉）；
     * ② 通过 {@link ModerationTargetHandler#ownership(Long)} 读取**含软删行**的作者并强校验为申诉人本人
     * （非本人 403，目标物理不存在 404）。
     *
     * <p>第 ② 步是安全边界：没有它，任何登录用户枚举 targetId 就能替他人被删内容提交申诉，
     * 并借 {@code GET /api/appeals/{id}} 的 {@code originReason} 泄露他人的原删除理由、
     * 甚至通过「原处置人回避」规则反推处置版主。
     */
    private ModerationLog requireDeletionLog(String appealType, String targetType, Long targetId,
                                             Long applicantId) {
        ModerationLog origin = findOrigin(appealType, targetType, targetId);
        if (origin == null) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "未找到该内容的治理删除记录，无法申诉");
        }
        if (applicantId.equals(origin.getOperatorId())) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "内容由本人删除，不支持申诉");
        }
        ModerationTargetHandler.TargetOwnership ownership;
        try {
            ownership = registry.of(targetType).ownership(targetId);
        } catch (BizException e) {
            if (e.getErrorCode() == ErrorCode.NOT_FOUND) {
                throw new BizException(ErrorCode.NOT_FOUND, "目标内容不存在，无法申诉");
            }
            throw e;
        }
        if (ownership == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "目标内容不存在，无法申诉");
        }
        if (!applicantId.equals(ownership.authorId())) {
            throw new BizException(ErrorCode.FORBIDDEN, "只能申诉自己的内容");
        }
        return origin;
    }

    /** 30 天窗口内同一目标进入终态的次数上限 */
    private void assertAttemptLimit(Long applicantId, String appealType, String targetType, Long targetId) {
        int attempts = appealMapper.countRecentByTarget(applicantId, appealType, targetType, targetId,
                LocalDateTime.now().minusDays(ATTEMPT_WINDOW_DAYS));
        if (attempts >= maxAttemptsPerTarget) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED,
                    "同一处罚 " + ATTEMPT_WINDOW_DAYS + " 天内最多申诉 " + maxAttemptsPerTarget + " 次");
        }
    }

    // ==================================================================
    // 快照 / 写入 / 组装
    // ==================================================================

    /** origin 快照：最近一条成功的原治理动作（无记录返回 null） */
    private ModerationLog findOrigin(String appealType, String targetType, Long targetId) {
        List<String> actions = AppealType.originActionsOf(appealType, targetType);
        if (actions.isEmpty()) {
            return null;
        }
        return moderationLogMapper.findLatestSuccess(targetType, targetId, actions);
    }

    private Appeal newAppeal(Long applicantId, String appealType, String targetType, Long targetId,
                             Long contextId, String targetTitle, String reason, String evidence,
                             ModerationLog origin) {
        Appeal appeal = new Appeal();
        appeal.setApplicantId(applicantId);
        appeal.setAppealType(appealType);
        appeal.setTargetType(targetType);
        appeal.setTargetId(targetId);
        appeal.setContextId(contextId);
        appeal.setTargetTitle(targetTitle);
        appeal.setOriginLogId(origin == null ? null : origin.getId());
        appeal.setOriginOperatorId(origin == null ? null : origin.getOperatorId());
        appeal.setOriginReason(origin == null ? null : truncate(origin.getDetail(), MAX_ORIGIN_REASON_LENGTH));
        appeal.setReason(reason);
        appeal.setEvidenceUrls(evidence);
        appeal.setStatus(AppealStatus.PENDING);
        // 在途哨兵：配合 uk_appeal_active_guard 在 MySQL 与 H2 上都原子防重
        appeal.setPendingGuard(1L);
        return appeal;
    }

    /** 短事务仅 insert；唯一键冲突 → 409「该处罚已有在途申诉」 */
    private Long insertPending(Appeal appeal) {
        Long appealId = transactionTemplate.execute(status -> {
            try {
                appealMapper.insert(appeal);
            } catch (DuplicateKeyException e) {
                throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "该处罚已有在途申诉，请等待处理");
            }
            return appeal.getId();
        });
        if (appealId == null) {
            throw new BizException(ErrorCode.INTERNAL_ERROR, "申诉创建失败，请稍后重试");
        }
        return appealId;
    }

    private Appeal requireAppeal(Long appealId) {
        return Optional.ofNullable(appealMapper.selectById(appealId))
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "申诉不存在"));
    }

    /** 后台批量组装：申诉人 / 审理人一次查回（禁止 N+1） */
    private List<AdminAppealItem> assembleAdminItems(List<Appeal> appeals) {
        if (appeals.isEmpty()) {
            return List.of();
        }
        Set<Long> userIds = new LinkedHashSet<>();
        appeals.forEach(appeal -> {
            userIds.add(appeal.getApplicantId());
            if (appeal.getHandledBy() != null) {
                userIds.add(appeal.getHandledBy());
            }
        });
        Map<Long, UserBrief> briefs = userService.findBriefs(userIds.stream().filter(Objects::nonNull).toList());
        return appeals.stream().map(appeal -> AppealConverter.toAdminItem(appeal, briefs)).toList();
    }

    /** 待审计数；appealType 为 null 时统计全部 */
    private int countByType(String appealType) {
        LambdaQueryWrapper<Appeal> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Appeal::getStatus, AppealStatus.PENDING);
        if (appealType != null) {
            wrapper.eq(Appeal::getAppealType, appealType);
        }
        return Math.toIntExact(appealMapper.selectCount(wrapper));
    }

    /**
     * 后台详情的目标体检：{@code targetGone}（已不可读 / 已逻辑删除）+ {@code ownershipVerified}（归属已强校验）。
     *
     * <p>统一走 {@link ModerationTargetHandler#ownership(Long)}（含软删行）：
     * 这样「内容已删除」的申诉也能据实标注归属校验结果，不再一律 {@code ownershipVerified=false}。
     * 远端异常不阻断详情（降级为 {@code targetGone=false / ownershipVerified=false}），审核人据此人工判断。
     */
    private TargetCheck checkTarget(Appeal appeal) {
        String targetType = appeal.getTargetType();
        if (AppealType.isAccountType(appeal.getAppealType()) || ReportTargetType.USER.equals(targetType)) {
            // 账号类：归属就是 applicantId 本身，不存在「内容作者」这一层
            return new TargetCheck(false, true);
        }
        try {
            ModerationTargetHandler.TargetOwnership ownership = registry.of(targetType).ownership(appeal.getTargetId());
            if (ownership == null) {
                return new TargetCheck(true, false);
            }
            boolean owner = appeal.getApplicantId().equals(ownership.authorId());
            return new TargetCheck(ownership.deleted(), owner);
        } catch (BizException e) {
            if (e.getErrorCode() == ErrorCode.NOT_FOUND) {
                return new TargetCheck(true, false);
            }
            log.warn("后台申诉详情读取目标失败，降级展示: appealId={}, err={}", appeal.getId(), e.getMessage());
            return new TargetCheck(false, false);
        } catch (RuntimeException e) {
            log.warn("后台申诉详情读取目标异常，降级展示: appealId={}, err={}", appeal.getId(), e.toString());
            return new TargetCheck(false, false);
        }
    }

    private static Long contextIdOf(ModerationTargetHandler.AdminTargetRef ref) {
        ModerationTargetHandler.TargetParents parents = ref.parents();
        if (parents == null) {
            return null;
        }
        if (parents.postId() != null) {
            return parents.postId();
        }
        return parents.questionId();
    }

    // ==================================================================
    // 事件与审计文案
    // ==================================================================

    private static AppealResolvedEvent toEvent(Appeal appeal, Long operatorId, boolean approved,
                                               String note, String restorationStatus) {
        return new AppealResolvedEvent(appeal.getId(), appeal.getApplicantId(), operatorId,
                appeal.getAppealType(), appeal.getTargetType(), appeal.getTargetId(), appeal.getContextId(),
                appeal.getTargetTitle(), approved, note, restorationStatus);
    }

    /**
     * 审计 detail（≤500）：结论 + 类型 + 目标 + 恢复结果 + 备注；
     * ADMIN 豁免原处置人回避时追加 {@code [原处置人复核]} 标记（合规留痕）。
     */
    private static String buildDetail(Appeal appeal, boolean approved, String restoration, String note,
                                      boolean originalOperator) {
        StringBuilder detail = new StringBuilder(approved ? "申诉通过" : "申诉驳回");
        detail.append("｜类型=").append(appeal.getAppealType())
                .append("｜目标=").append(appeal.getTargetType()).append('#').append(appeal.getTargetId());
        if (approved) {
            detail.append("｜恢复=").append(restoration == null ? RestorationStatus.NONE : restoration);
        }
        if (StringUtils.hasText(note)) {
            detail.append("｜备注=").append(note);
        }
        if (originalOperator) {
            detail.append(' ').append(ORIGINAL_OPERATOR_MARK);
        }
        return detail.toString();
    }

    /** PENDING 审计占位文案 */
    private static String describe(Appeal appeal) {
        return appeal.getTargetType() + "#" + appeal.getTargetId();
    }

    // ==================================================================
    // 参数归一
    // ==================================================================

    private static String normalizeDecision(String raw) {
        if (!StringUtils.hasText(raw)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "审理结论不能为空");
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        if (!DECISION_APPROVE.equals(normalized) && !DECISION_REJECT.equals(normalized)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "审理结论仅支持 APPROVE / REJECT");
        }
        return normalized;
    }

    /** 驳回必填 1–255；通过可空；超长直接拒绝（不静默截断，避免结论被截掉半句） */
    private static String normalizeNote(String raw, String decision) {
        if (!StringUtils.hasText(raw)) {
            if (DECISION_REJECT.equals(decision)) {
                throw new BizException(ErrorCode.VALIDATION_FAILED, "驳回时必须填写驳回原因");
            }
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.length() > MAX_NOTE_LENGTH) {
            throw new BizException(ErrorCode.VALIDATION_FAILED,
                    "审理备注最多 " + MAX_NOTE_LENGTH + " 个字符");
        }
        return trimmed;
    }

    /** 申诉理由 trim 后 10–1000 字 */
    private static String normalizeReason(String raw) {
        if (!StringUtils.hasText(raw)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "申诉理由不能为空");
        }
        String trimmed = raw.trim();
        if (trimmed.length() < MIN_REASON_LENGTH) {
            throw new BizException(ErrorCode.VALIDATION_FAILED,
                    "申诉理由至少 " + MIN_REASON_LENGTH + " 个字符");
        }
        if (trimmed.length() > MAX_REASON_LENGTH) {
            throw new BizException(ErrorCode.VALIDATION_FAILED,
                    "申诉理由最多 " + MAX_REASON_LENGTH + " 个字符");
        }
        return trimmed;
    }

    /**
     * 举证归一：条数上限 + 只允许站内相对路径（显式拒绝外链与脚本协议）+ 序列化为 JSON 数组。
     *
     * @return 落库字符串；无举证返回 {@code null}
     */
    private String normalizeEvidence(List<String> urls) {
        if (urls == null || urls.isEmpty()) {
            return null;
        }
        if (urls.size() > maxEvidenceUrls) {
            throw new BizException(ErrorCode.VALIDATION_FAILED,
                    "举证链接最多 " + maxEvidenceUrls + " 条");
        }
        List<String> cleaned = new ArrayList<>(urls.size());
        for (String raw : urls) {
            if (!StringUtils.hasText(raw)) {
                throw new BizException(ErrorCode.VALIDATION_FAILED, "举证链接不能为空");
            }
            String url = raw.trim();
            String lower = url.toLowerCase(Locale.ROOT);
            boolean external = lower.startsWith("http://") || lower.startsWith("https://")
                    || lower.startsWith("javascript:") || lower.startsWith("data:")
                    || url.startsWith("//");
            if (external || !url.startsWith("/")) {
                throw new BizException(ErrorCode.VALIDATION_FAILED,
                        "举证只支持站内相对路径（以 / 开头），不允许外链或脚本协议");
            }
            if (url.length() > MAX_EVIDENCE_URL_LENGTH) {
                throw new BizException(ErrorCode.VALIDATION_FAILED, "举证链接过长");
            }
            cleaned.add(url);
        }
        try {
            return objectMapper.writeValueAsString(cleaned);
        } catch (JsonProcessingException e) {
            throw new BizException(ErrorCode.INTERNAL_ERROR, "举证序列化失败");
        }
    }

    /** 举证反序列化：历史脏数据不阻断查询（降级为 null） */
    private List<String> parseEvidence(String json) {
        if (!StringUtils.hasText(json)) {
            return null;
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<String>>() {
            });
        } catch (JsonProcessingException e) {
            log.warn("申诉举证反序列化失败，按空处理: err={}", e.getMessage());
            return null;
        }
    }

    private static String trimToNull(String raw) {
        return StringUtils.hasText(raw) ? raw.trim() : null;
    }

    /** 快照标题：空白回退默认文案，超长按 code point 截断（不留半代理对） */
    private static String titleOf(String raw, String fallback) {
        String snippet = TextSnippets.of(raw, MAX_TITLE_LENGTH);
        return snippet.isEmpty() ? fallback : snippet;
    }

    private static String truncate(String raw, int max) {
        if (raw == null) {
            return null;
        }
        return raw.length() > max ? raw.substring(0, max) : raw;
    }

    /** 后台详情目标体检结果 */
    private record TargetCheck(boolean targetGone, boolean ownershipVerified) {
    }
}
