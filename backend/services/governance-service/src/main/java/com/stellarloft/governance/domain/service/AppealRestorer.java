package com.stellarloft.governance.domain.service;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.governance.client.UserFacade;
import com.stellarloft.governance.entity.Appeal;
import com.stellarloft.identity.api.UserPunishmentSnapshot;
import com.stellarloft.moderation.api.ModerationTargetHandler;
import com.stellarloft.moderation.api.ReportTargetType;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;

/**
 * 申诉通过后的联动恢复策略。
 *
 * <p><b>必须在 DB 事务外调用</b>：这里全部是跨服务 RPC，事务内调用会把数据库连接和行锁
 * 一起挂在网络 IO 上。
 *
 * <p><b>一律走最底层 {@link UserFacade} / {@link ModerationTargetHandler}</b>，
 * 不经过 governance 的 {@code PunishmentService} / {@code ModerationService}：
 * 后两者会额外写一条 {@code USER_UNBAN} / {@code POST_UNHIDE} 审计并抛
 * {@code AccountPunishmentLiftedEvent} / {@code ContentModeratedEvent}，
 * 与「申诉闭环只写一条 APPEAL_APPROVE」的口径冲突（会造成同一动作两条混淆日志 + 两条站内信）。
 *
 * <p>返回 {@link RestorationStatus} 常量，<b>永不返回 FAILED</b>：失败直接抛异常，
 * 由调用方（{@code AppealServiceImpl}）把审计标 FAILED 并把工单退回 PENDING。
 *
 * <p>分派表（先判「是否已恢复」，避免无谓远端调用与误标）：
 * <table border="1">
 *   <caption>联动恢复分派</caption>
 *   <tr><th>appealType</th><th>前置判定</th><th>动作</th><th>返回</th></tr>
 *   <tr><td>USER_BAN</td><td>status == ACTIVE</td><td>跳过</td><td>ALREADY_RESTORED</td></tr>
 *   <tr><td>USER_BAN</td><td>status == BANNED</td><td>unban</td><td>RESTORED</td></tr>
 *   <tr><td>USER_BAN</td><td>status 为 DISABLED 等其它态</td><td>跳过</td><td>MANUAL_REQUIRED</td></tr>
 *   <tr><td>USER_MUTE</td><td>status != ACTIVE（BANNED / DISABLED）</td><td>跳过</td><td>MANUAL_REQUIRED</td></tr>
 *   <tr><td>USER_MUTE</td><td>ACTIVE 且 mutedUntil 为空或已过期</td><td>跳过</td><td>ALREADY_RESTORED</td></tr>
 *   <tr><td>USER_MUTE</td><td>ACTIVE 且仍禁言</td><td>unmute</td><td>RESTORED</td></tr>
 *   <tr><td>CONTENT_HIDE</td><td>status == PUBLISHED</td><td>跳过</td><td>ALREADY_RESTORED</td></tr>
 *   <tr><td>CONTENT_HIDE</td><td>status == HIDDEN</td><td>applyFlag(HIDE, false)</td><td>RESTORED</td></tr>
 *   <tr><td>CONTENT_HIDE</td><td>DRAFT / PENDING / REJECTED 等</td><td>跳过</td><td>MANUAL_REQUIRED</td></tr>
 *   <tr><td>CONTENT_REJECT</td><td>status == PUBLISHED</td><td>跳过</td><td>ALREADY_RESTORED</td></tr>
 *   <tr><td>CONTENT_REJECT</td><td>status == REJECTED</td><td>approveRejected</td><td>RESTORED</td></tr>
 *   <tr><td>CONTENT_DELETE</td><td>——</td><td>无远端调用</td><td>MANUAL_REQUIRED</td></tr>
 * </table>
 *
 * <p><b>「已恢复」只认目标终态</b>：{@code USER_BAN} 只认 ACTIVE（DISABLED 是停用 / 注销冻结，
 * 不是「已解封」）；{@code CONTENT_HIDE} 只认 PUBLISHED。
 * 其它中间态一律 {@link RestorationStatus#MANUAL_REQUIRED}，
 * 否则会给用户发出「状态已恢复，现可正常登录」的错误承诺。
 *
 * <p>{@code adminRef} 抛 20004（目标已被物理清理）时，{@code CONTENT_HIDE} / {@code CONTENT_REJECT}
 * 返回 {@link RestorationStatus#MANUAL_REQUIRED}（人工核对），<b>不</b>抛异常回退——
 * 目标已不可恢复，回退 PENDING 也修不好，只会让管理员反复点。
 */
@Slf4j
@Component
public class AppealRestorer {

    /** 账号态：正常可用（「已恢复」的唯一定义） */
    private static final String USER_STATUS_ACTIVE = "ACTIVE";

    /** 账号态：封禁中 */
    private static final String USER_STATUS_BANNED = "BANNED";

    /** 内容态：已发布（隐藏 / 驳回的恢复目标态） */
    private static final String CONTENT_STATUS_PUBLISHED = "PUBLISHED";

    /** 内容态：被隐藏 */
    private static final String CONTENT_STATUS_HIDDEN = "HIDDEN";

    /** 内容态：审核驳回 */
    private static final String CONTENT_STATUS_REJECTED = "REJECTED";

    private final UserFacade userService;
    private final ModerationTargetRegistry registry;

    /** 可注入时钟（单测用固定时钟判定禁言是否已到期） */
    private final Clock clock;

    /** 生产装配：系统时钟 */
    @Autowired
    public AppealRestorer(UserFacade userService, ModerationTargetRegistry registry) {
        this(userService, registry, Clock.system(ZoneId.of("Asia/Shanghai")));
    }

    /** 单测装配：固定时钟 */
    public AppealRestorer(UserFacade userService, ModerationTargetRegistry registry, Clock clock) {
        this.userService = userService;
        this.registry = registry;
        this.clock = clock;
    }

    /**
     * 执行联动恢复（必须在 DB 事务外调用）。
     *
     * @param operatorId 审理人（作为解封 / 解禁 / 隐藏撤销的操作人写入远端审计）
     * @param appeal     已抢占为 PROCESSING 的工单
     * @return {@link RestorationStatus} 常量（NONE 除外）
     * @throws BizException 远端不可用或状态冲突（调用方据此回退 PENDING 并写 FAILED 审计）
     */
    public String restore(Long operatorId, Appeal appeal) {
        String appealType = appeal.getAppealType();
        if (appealType == null) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "申诉类型为空，无法执行联动恢复");
        }
        return switch (appealType) {
            case AppealType.USER_BAN -> restoreBan(operatorId, appeal);
            case AppealType.USER_MUTE -> restoreMute(operatorId, appeal);
            case AppealType.CONTENT_HIDE -> restoreHide(appeal);
            case AppealType.CONTENT_REJECT -> restoreReject(appeal);
            case AppealType.CONTENT_DELETE -> {
                // 逻辑删除后内容不可读，无法自动恢复；通过后不改任何数据，交管理员人工处理
                log.info("内容删除类申诉不自动恢复，转人工: appealId={}, targetType={}, targetId={}",
                        appeal.getId(), appeal.getTargetType(), appeal.getTargetId());
                yield RestorationStatus.MANUAL_REQUIRED;
            }
            default -> throw new BizException(ErrorCode.VALIDATION_FAILED,
                    "不支持的申诉类型：" + appealType);
        };
    }

    /** USER_BAN：仍是 BANNED 才解封；ACTIVE 视为已恢复；DISABLED 等其它态转人工 */
    private String restoreBan(Long operatorId, Appeal appeal) {
        Long userId = appeal.getTargetId() == null ? appeal.getApplicantId() : appeal.getTargetId();
        UserPunishmentSnapshot snapshot = userService.punishmentStatus(userId);
        String status = snapshot == null ? null : snapshot.status();
        if (USER_STATUS_BANNED.equals(status)) {
            userService.unban(operatorId, userId);
            return RestorationStatus.RESTORED;
        }
        if (USER_STATUS_ACTIVE.equals(status)) {
            log.info("封禁申诉恢复跳过：用户已恢复为 ACTIVE, appealId={}, userId={}",
                    appeal.getId(), userId);
            return RestorationStatus.ALREADY_RESTORED;
        }
        // DISABLED（停用 / 注销冻结）或状态不可读：解封不是用户要的结果，交人工核对。
        // 若这里返 ALREADY_RESTORED，会向用户发出「账号相关状态已恢复，现可正常登录」的错误承诺。
        log.warn("封禁申诉恢复转人工：用户当前非 ACTIVE 也非 BANNED, appealId={}, userId={}, status={}",
                appeal.getId(), userId, status);
        return RestorationStatus.MANUAL_REQUIRED;
    }

    /** USER_MUTE：仅 ACTIVE 且禁言仍有效才解禁；BANNED / DISABLED 转人工 */
    private String restoreMute(Long operatorId, Appeal appeal) {
        Long userId = appeal.getTargetId() == null ? appeal.getApplicantId() : appeal.getTargetId();
        UserPunishmentSnapshot snapshot = userService.punishmentStatus(userId);
        String status = snapshot == null ? null : snapshot.status();
        if (!USER_STATUS_ACTIVE.equals(status)) {
            // ban() / disableUser() 会清空 muted_until，此时「无禁言」只是副作用，不能当作已恢复
            log.warn("禁言申诉恢复转人工：用户当前非 ACTIVE, appealId={}, userId={}, status={}",
                    appeal.getId(), userId, status);
            return RestorationStatus.MANUAL_REQUIRED;
        }
        LocalDateTime mutedUntil = snapshot.mutedUntil();
        if (mutedUntil == null || !mutedUntil.isAfter(LocalDateTime.now(clock))) {
            log.info("禁言申诉恢复跳过：禁言已到期或不存在, appealId={}, userId={}, mutedUntil={}",
                    appeal.getId(), userId, mutedUntil);
            return RestorationStatus.ALREADY_RESTORED;
        }
        userService.unmute(operatorId, userId);
        return RestorationStatus.RESTORED;
    }

    /** CONTENT_HIDE：HIDDEN → 取消隐藏；PUBLISHED 视为已恢复；其它中间态转人工 */
    private String restoreHide(Appeal appeal) {
        ModerationTargetHandler.AdminTargetRef ref = readAdminRef(appeal);
        if (ref == null) {
            return RestorationStatus.MANUAL_REQUIRED;
        }
        if (CONTENT_STATUS_PUBLISHED.equals(ref.status())) {
            log.info("隐藏申诉恢复跳过：内容已发布, appealId={}, targetType={}, targetId={}",
                    appeal.getId(), appeal.getTargetType(), appeal.getTargetId());
            return RestorationStatus.ALREADY_RESTORED;
        }
        if (!CONTENT_STATUS_HIDDEN.equals(ref.status())) {
            // DRAFT / PENDING / REJECTED：不是「已恢复公开」，交人工判断（与 restoreReject 同口径）
            log.warn("隐藏申诉恢复转人工：内容状态不是 HIDDEN, appealId={}, targetType={}, targetId={}, status={}",
                    appeal.getId(), appeal.getTargetType(), appeal.getTargetId(), ref.status());
            return RestorationStatus.MANUAL_REQUIRED;
        }
        registry.of(appeal.getTargetType())
                .applyFlag(appeal.getTargetId(), ModerationTargetHandler.Flag.HIDE, false);
        return RestorationStatus.RESTORED;
    }

    /** CONTENT_REJECT：REJECTED → 恢复发布（approveRejected），PUBLISHED 视为已恢复 */
    private String restoreReject(Appeal appeal) {
        ModerationTargetHandler.AdminTargetRef ref = readAdminRef(appeal);
        if (ref == null) {
            return RestorationStatus.MANUAL_REQUIRED;
        }
        String status = ref.status();
        if (CONTENT_STATUS_PUBLISHED.equals(status)) {
            log.info("驳回申诉恢复跳过：内容已发布, appealId={}, targetType={}, targetId={}",
                    appeal.getId(), appeal.getTargetType(), appeal.getTargetId());
            return RestorationStatus.ALREADY_RESTORED;
        }
        if (!CONTENT_STATUS_REJECTED.equals(status)) {
            // DRAFT / PENDING / HIDDEN / DELETED 等：不在本类型的自动恢复范围内，交人工判断
            log.warn("驳回申诉恢复转人工：内容状态不是 REJECTED, appealId={}, targetType={}, targetId={}, status={}",
                    appeal.getId(), appeal.getTargetType(), appeal.getTargetId(), status);
            return RestorationStatus.MANUAL_REQUIRED;
        }
        registry.of(appeal.getTargetType()).approveRejected(appeal.getTargetId());
        return RestorationStatus.RESTORED;
    }

    /**
     * 读后台引用；目标已被物理清理（20004）返回 {@code null}，由调用方降级为人工核对。
     * 其它错误（服务不可用 / 500）原样上抛，触发回退 PENDING。
     */
    private ModerationTargetHandler.AdminTargetRef readAdminRef(Appeal appeal) {
        if (!isContentTarget(appeal.getTargetType())) {
            throw new BizException(ErrorCode.VALIDATION_FAILED,
                    "申诉目标类型不合法：" + appeal.getTargetType());
        }
        try {
            return registry.of(appeal.getTargetType()).adminRef(appeal.getTargetId());
        } catch (BizException e) {
            if (e.getErrorCode() == ErrorCode.NOT_FOUND) {
                log.warn("申诉目标已不存在，转人工核对: appealId={}, targetType={}, targetId={}",
                        appeal.getId(), appeal.getTargetType(), appeal.getTargetId());
                return null;
            }
            throw e;
        }
    }

    /** 可读内容目标（排除 USER / MESSAGE 等不支持 adminRef 的类型） */
    private static boolean isContentTarget(String targetType) {
        return ReportTargetType.POST.equals(targetType)
                || ReportTargetType.QUESTION.equals(targetType)
                || ReportTargetType.ANSWER.equals(targetType);
    }
}
