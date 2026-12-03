package com.stellarloft.governance.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.governance.client.UserFacade;
import com.stellarloft.governance.domain.service.AppealRestorer;
import com.stellarloft.governance.domain.service.ModerationTargetRegistry;
import com.stellarloft.governance.dto.AppealCreateRequest;
import com.stellarloft.governance.dto.BanAppealCreateRequest;
import com.stellarloft.governance.entity.Appeal;
import com.stellarloft.governance.entity.ModerationLog;
import com.stellarloft.governance.map.AppealMapper;
import com.stellarloft.governance.map.ModerationLogMapper;
import com.stellarloft.governance.service.ModerationAuditTemplate;
import com.stellarloft.governance.support.AppealRateLimiter;
import com.stellarloft.governance.vo.AppealCreatedResponse;
import com.stellarloft.identity.api.BannedAccountSnapshot;
import com.stellarloft.identity.api.BannedAccountVerifyRequest;
import com.stellarloft.identity.api.UserBrief;
import com.stellarloft.identity.api.UserPunishmentSnapshot;
import com.stellarloft.moderation.api.AuditRecorder;
import com.stellarloft.moderation.api.ModerationTargetHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link AppealServiceImpl} 提交 / 查询 / 撤回侧单测。
 *
 * <p>覆盖：5 类提交前置校验（正反各一）、封禁申诉凭证核验与错误透传、频控 429、
 * 30 天上限 409、并发重复（唯一键）409、举证越界 10001、非本人详情 404、撤回非 PENDING 409。
 *
 * <p>真实 SQL（唯一键 / CAS / 计数）由 {@code AppealMapperTest} 在 H2 上验证；
 * 本类只验证编排与错误码映射。
 */
class AppealServiceImplTest {

    private static final long APPLICANT_ID = 100L;
    private static final long OPERATOR_ID = 7L;
    private static final long TARGET_ID = 999L;
    private static final long APPEAL_ID = 1L;

    private AppealMapper appealMapper;
    private ModerationLogMapper moderationLogMapper;
    private ModerationTargetRegistry registry;
    private ModerationTargetHandler handler;
    private UserFacade userFacade;
    private AppealRateLimiter rateLimiter;
    private AppealRestorer appealRestorer;
    private AuditRecorder auditRecorder;
    private ApplicationEventPublisher eventPublisher;
    private AppealServiceImpl service;

    @BeforeEach
    void setUp() {
        appealMapper = mock(AppealMapper.class);
        moderationLogMapper = mock(ModerationLogMapper.class);
        registry = mock(ModerationTargetRegistry.class);
        handler = mock(ModerationTargetHandler.class);
        userFacade = mock(UserFacade.class);
        rateLimiter = mock(AppealRateLimiter.class);
        appealRestorer = mock(AppealRestorer.class);
        auditRecorder = mock(AuditRecorder.class);
        eventPublisher = mock(ApplicationEventPublisher.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        TransactionTemplate transactionTemplate = new TransactionTemplate(txManager);

        service = new AppealServiceImpl(appealMapper, moderationLogMapper, registry, userFacade, rateLimiter,
                appealRestorer, auditRecorder, mock(ModerationAuditTemplate.class), eventPublisher,
                transactionTemplate, new ObjectMapper());

        when(registry.of(anyString())).thenReturn(handler);
        when(userFacade.requireActiveUser(anyLong()))
                .thenReturn(new UserBrief(APPLICANT_ID, "u", "用户", null, "USER"));
        when(userFacade.findBriefs(any())).thenReturn(Map.of());
        when(moderationLogMapper.findLatestSuccess(anyString(), anyLong(), any())).thenReturn(null);
        when(appealMapper.countRecentByTarget(anyLong(), anyString(), anyString(), anyLong(), any()))
                .thenReturn(0);
        // insert 回填雪花 ID；selectById 返回同一条（模拟事务外重读）
        doAnswer(invocation -> {
            Appeal appeal = invocation.getArgument(0);
            appeal.setId(APPEAL_ID);
            appeal.setCreatedAt(LocalDateTime.of(2026, 3, 1, 12, 0));
            return 1;
        }).when(appealMapper).insert(any(Appeal.class));
        when(appealMapper.selectById(APPEAL_ID)).thenAnswer(invocation -> savedAppeal);
    }

    /** 最近一次 insert 的实体（模拟 DB 中的那一行） */
    private Appeal savedAppeal;

    private void captureInsert() {
        doAnswer(invocation -> {
            Appeal appeal = invocation.getArgument(0);
            appeal.setId(APPEAL_ID);
            appeal.setCreatedAt(LocalDateTime.of(2026, 3, 1, 12, 0));
            savedAppeal = appeal;
            return 1;
        }).when(appealMapper).insert(any(Appeal.class));
    }

    private static AppealCreateRequest request(String appealType, String targetType, Long targetId,
                                               String reason, List<String> evidence) {
        return new AppealCreateRequest(appealType, targetType, targetId, reason, evidence);
    }

    private static ModerationTargetHandler.AdminTargetRef ref(Long authorId, String status) {
        return new ModerationTargetHandler.AdminTargetRef(TARGET_ID, authorId, "标题", status,
                false, false, false, null);
    }

    private static ModerationLog log(long id, long operatorId, String detail) {
        ModerationLog row = new ModerationLog();
        row.setId(id);
        row.setOperatorId(operatorId);
        row.setAction("POST_HIDE");
        row.setTargetType("POST");
        row.setTargetId(TARGET_ID);
        row.setDetail(detail);
        row.setStatus("SUCCESS");
        return row;
    }

    // ===== ① 五类前置校验：正例 =====

    @Test
    void contentHideAppealIsCreatedWithOriginSnapshot() {
        captureInsert();
        when(handler.adminRef(TARGET_ID)).thenReturn(ref(APPLICANT_ID, "HIDDEN"));
        when(moderationLogMapper.findLatestSuccess(eq("POST"), eq(TARGET_ID), any()))
                .thenReturn(log(55L, OPERATOR_ID, "含外链"));

        AppealCreatedResponse response = service.create(APPLICANT_ID,
                request("CONTENT_HIDE", "POST", TARGET_ID, "这是足够长的申诉理由文字", List.of("/uploads/a.png")));

        assertThat(response.id()).isEqualTo(APPEAL_ID);
        assertThat(response.status()).isEqualTo("PENDING");
        assertThat(savedAppeal.getPendingGuard()).isEqualTo(1L);
        assertThat(savedAppeal.getTargetTitle()).isEqualTo("标题");
        assertThat(savedAppeal.getOriginLogId()).isEqualTo(55L);
        assertThat(savedAppeal.getOriginOperatorId()).isEqualTo(OPERATOR_ID);
        assertThat(savedAppeal.getOriginReason()).isEqualTo("含外链");
        assertThat(savedAppeal.getEvidenceUrls()).isEqualTo("[\"/uploads/a.png\"]");
    }

    @Test
    void contentRejectAppealRequiresRejectedStatus() {
        captureInsert();
        when(handler.adminRef(TARGET_ID)).thenReturn(ref(APPLICANT_ID, "REJECTED"));

        service.create(APPLICANT_ID,
                request("CONTENT_REJECT", "ANSWER", TARGET_ID, "这是足够长的申诉理由文字", null));

        assertThat(savedAppeal.getAppealType()).isEqualTo("CONTENT_REJECT");
        assertThat(savedAppeal.getStatus()).isEqualTo("PENDING");
    }

    @Test
    void contentDeleteAppealVerifiesOwnershipFromDeletedRow() {
        captureInsert();
        when(moderationLogMapper.findLatestSuccess(eq("COMMENT"), eq(TARGET_ID), any()))
                .thenReturn(log(66L, OPERATOR_ID, "广告评论"));
        // 已逻辑删除的行仍能读到作者（content 侧绕过 @TableLogic），归属强校验通过
        when(handler.ownership(TARGET_ID))
                .thenReturn(new ModerationTargetHandler.TargetOwnership(TARGET_ID, APPLICANT_ID, true));

        service.create(APPLICANT_ID,
                request("CONTENT_DELETE", "COMMENT", TARGET_ID, "这是足够长的申诉理由文字", null));

        assertThat(savedAppeal.getTargetTitle()).isEqualTo("（已删除内容 #999）");
        assertThat(savedAppeal.getOriginOperatorId()).isEqualTo(OPERATOR_ID);
    }

    @Test
    void contentDeleteAppealOnOthersContentIsForbidden() {
        when(moderationLogMapper.findLatestSuccess(eq("COMMENT"), eq(TARGET_ID), any()))
                .thenReturn(log(66L, OPERATOR_ID, "广告评论"));
        when(handler.ownership(TARGET_ID))
                .thenReturn(new ModerationTargetHandler.TargetOwnership(TARGET_ID, 200L, true));

        assertThatThrownBy(() -> service.create(APPLICANT_ID,
                request("CONTENT_DELETE", "COMMENT", TARGET_ID, "这是足够长的申诉理由文字", null)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        verify(appealMapper, never()).insert(any(Appeal.class));
    }

    @Test
    void contentDeleteAppealOnMissingTargetIsNotFound() {
        when(moderationLogMapper.findLatestSuccess(eq("COMMENT"), eq(TARGET_ID), any()))
                .thenReturn(log(66L, OPERATOR_ID, "广告评论"));
        when(handler.ownership(TARGET_ID)).thenThrow(new BizException(ErrorCode.NOT_FOUND, "目标不存在"));

        assertThatThrownBy(() -> service.create(APPLICANT_ID,
                request("CONTENT_DELETE", "COMMENT", TARGET_ID, "这是足够长的申诉理由文字", null)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND));
        verify(appealMapper, never()).insert(any(Appeal.class));
    }

    @Test
    void userMuteAppealRequiresActiveAndMuted() {
        captureInsert();
        when(userFacade.punishmentStatus(APPLICANT_ID)).thenReturn(
                new UserPunishmentSnapshot(APPLICANT_ID, "ACTIVE", null,
                        LocalDateTime.now().plusHours(2), "引战"));
        when(moderationLogMapper.findLatestSuccess(eq("USER"), eq(APPLICANT_ID), any()))
                .thenReturn(log(77L, OPERATOR_ID, "引战"));

        service.create(APPLICANT_ID,
                request("USER_MUTE", "USER", APPLICANT_ID, "这是足够长的申诉理由文字", null));

        assertThat(savedAppeal.getTargetTitle()).isEqualTo("引战");
        assertThat(savedAppeal.getTargetId()).isEqualTo(APPLICANT_ID);
    }

    // ===== ① 五类前置校验：反例 =====

    @Test
    void typePairMismatchIsRejected() {
        assertThatThrownBy(() -> service.create(APPLICANT_ID,
                request("CONTENT_HIDE", "COMMENT", TARGET_ID, "这是足够长的申诉理由文字", null)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));
    }

    @Test
    void userBanCannotBeSubmittedThroughLoggedInEntry() {
        assertThatThrownBy(() -> service.create(APPLICANT_ID,
                request("USER_BAN", "USER", APPLICANT_ID, "这是足够长的申诉理由文字", null)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));
    }

    @Test
    void otherUsersContentCannotBeAppealed() {
        when(handler.adminRef(TARGET_ID)).thenReturn(ref(555L, "HIDDEN"));

        assertThatThrownBy(() -> service.create(APPLICANT_ID,
                request("CONTENT_HIDE", "POST", TARGET_ID, "这是足够长的申诉理由文字", null)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
    }

    @Test
    void wrongTargetStatusIsStateNotAllowed() {
        when(handler.adminRef(TARGET_ID)).thenReturn(ref(APPLICANT_ID, "PUBLISHED"));

        assertThatThrownBy(() -> service.create(APPLICANT_ID,
                request("CONTENT_HIDE", "POST", TARGET_ID, "这是足够长的申诉理由文字", null)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));
    }

    @Test
    void contentDeleteWithoutDeletionLogIsRejected() {
        when(moderationLogMapper.findLatestSuccess(eq("POST"), eq(TARGET_ID), any())).thenReturn(null);

        assertThatThrownBy(() -> service.create(APPLICANT_ID,
                request("CONTENT_DELETE", "POST", TARGET_ID, "这是足够长的申诉理由文字", null)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));
    }

    @Test
    void contentDeletedBySelfCannotBeAppealed() {
        when(moderationLogMapper.findLatestSuccess(eq("POST"), eq(TARGET_ID), any()))
                .thenReturn(log(88L, APPLICANT_ID, "自删"));

        assertThatThrownBy(() -> service.create(APPLICANT_ID,
                request("CONTENT_DELETE", "POST", TARGET_ID, "这是足够长的申诉理由文字", null)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));
    }

    @Test
    void notMutedAccountCannotSubmitMuteAppeal() {
        when(userFacade.punishmentStatus(APPLICANT_ID)).thenReturn(
                new UserPunishmentSnapshot(APPLICANT_ID, "ACTIVE", null, null, null));

        assertThatThrownBy(() -> service.create(APPLICANT_ID,
                request("USER_MUTE", "USER", APPLICANT_ID, "这是足够长的申诉理由文字", null)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));
    }

    @Test
    void bannedAccountMustUseBanEntry() {
        when(userFacade.punishmentStatus(APPLICANT_ID)).thenReturn(
                new UserPunishmentSnapshot(APPLICANT_ID, "BANNED", LocalDateTime.now().plusDays(1), null, "刷屏"));

        assertThatThrownBy(() -> service.create(APPLICANT_ID,
                request("USER_MUTE", "USER", APPLICANT_ID, "这是足够长的申诉理由文字", null)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));
    }

    @Test
    void tooShortReasonIsRejected() {
        assertThatThrownBy(() -> service.create(APPLICANT_ID,
                request("CONTENT_HIDE", "POST", TARGET_ID, "太短", null)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));
    }

    // ===== ② 封禁申诉：凭证核验 + 错误透传 =====

    @Test
    void banAppealUsesVerifiedSnapshot() {
        captureInsert();
        when(userFacade.verifyBannedCredentials(any(BannedAccountVerifyRequest.class)))
                .thenReturn(new BannedAccountSnapshot(APPLICANT_ID, LocalDateTime.now().plusDays(3), "恶意刷屏"));
        when(moderationLogMapper.findLatestSuccess(eq("USER"), eq(APPLICANT_ID), any()))
                .thenReturn(log(99L, OPERATOR_ID, "恶意刷屏"));

        AppealCreatedResponse response = service.createBanAppeal("1.2.3.4", "UA",
                new BanAppealCreateRequest("alice", "pwd", "这是足够长的申诉理由文字", null));

        assertThat(response.id()).isEqualTo(APPEAL_ID);
        assertThat(savedAppeal.getAppealType()).isEqualTo("USER_BAN");
        assertThat(savedAppeal.getTargetType()).isEqualTo("USER");
        assertThat(savedAppeal.getTargetTitle()).isEqualTo("恶意刷屏");
        ArgumentCaptor<BannedAccountVerifyRequest> captor =
                ArgumentCaptor.forClass(BannedAccountVerifyRequest.class);
        verify(userFacade).verifyBannedCredentials(captor.capture());
        assertThat(captor.getValue().clientIp()).isEqualTo("1.2.3.4");
        assertThat(captor.getValue().userAgent()).isEqualTo("UA");
    }

    @Test
    void banAppealPropagatesCredentialErrors() {
        when(userFacade.verifyBannedCredentials(any()))
                .thenThrow(new BizException(ErrorCode.BAD_CREDENTIALS));

        assertThatThrownBy(() -> service.createBanAppeal("1.2.3.4", "UA",
                new BanAppealCreateRequest("alice", "wrong", "这是足够长的申诉理由文字", null)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.BAD_CREDENTIALS));
        verify(appealMapper, never()).insert(any(Appeal.class));
    }

    // ===== ③ 频控 429 =====

    @Test
    void rateLimitViolationPropagates() {
        doAnswer(invocation -> {
            throw new BizException(ErrorCode.TOO_MANY_REQUESTS, "申诉太频繁，请稍后再试");
        }).when(rateLimiter).tryAcquire(APPLICANT_ID);

        assertThatThrownBy(() -> service.create(APPLICANT_ID,
                request("CONTENT_HIDE", "POST", TARGET_ID, "这是足够长的申诉理由文字", null)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.TOO_MANY_REQUESTS));
        verify(appealMapper, never()).insert(any(Appeal.class));
    }

    // ===== ④ 30 天上限 409 =====

    @Test
    void thirtyDayAttemptLimitIsEnforced() {
        when(handler.adminRef(TARGET_ID)).thenReturn(ref(APPLICANT_ID, "HIDDEN"));
        when(appealMapper.countRecentByTarget(eq(APPLICANT_ID), eq("CONTENT_HIDE"), eq("POST"),
                eq(TARGET_ID), any())).thenReturn(2);

        assertThatThrownBy(() -> service.create(APPLICANT_ID,
                request("CONTENT_HIDE", "POST", TARGET_ID, "这是足够长的申诉理由文字", null)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));
        verify(appealMapper, never()).insert(any(Appeal.class));
    }

    // ===== ⑤ 并发重复：唯一键 → 409 =====

    @Test
    void duplicateInFlightAppealBecomesStateNotAllowed() {
        when(handler.adminRef(TARGET_ID)).thenReturn(ref(APPLICANT_ID, "HIDDEN"));
        doAnswer(invocation -> {
            throw new DuplicateKeyException("uk_appeal_active_guard");
        }).when(appealMapper).insert(any(Appeal.class));

        assertThatThrownBy(() -> service.create(APPLICANT_ID,
                request("CONTENT_HIDE", "POST", TARGET_ID, "这是足够长的申诉理由文字", null)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));
    }

    // ===== ⑥ 举证越界 10001 =====

    @Test
    void tooManyEvidenceUrlsIsRejected() {
        assertThatThrownBy(() -> service.create(APPLICANT_ID,
                request("CONTENT_HIDE", "POST", TARGET_ID, "这是足够长的申诉理由文字",
                        List.of("/1", "/2", "/3", "/4", "/5", "/6"))))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));
    }

    @Test
    void externalEvidenceUrlIsRejected() {
        assertThatThrownBy(() -> service.create(APPLICANT_ID,
                request("CONTENT_HIDE", "POST", TARGET_ID, "这是足够长的申诉理由文字",
                        List.of("https://evil.example.com/x.png"))))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));
    }

    @Test
    void javascriptEvidenceUrlIsRejected() {
        assertThatThrownBy(() -> service.create(APPLICANT_ID,
                request("CONTENT_HIDE", "POST", TARGET_ID, "这是足够长的申诉理由文字",
                        List.of("javascript:alert(1)"))))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));
    }

    @Test
    void protocolRelativeEvidenceUrlIsRejected() {
        assertThatThrownBy(() -> service.create(APPLICANT_ID,
                request("CONTENT_HIDE", "POST", TARGET_ID, "这是足够长的申诉理由文字",
                        List.of("//evil.example.com/x.png"))))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));
    }

    // ===== ⑦ 非本人详情 404 =====

    @Test
    void otherUsersAppealDetailIsNotFound() {
        Appeal row = new Appeal();
        row.setId(APPEAL_ID);
        row.setApplicantId(555L);
        row.setStatus("PENDING");
        when(appealMapper.selectById(APPEAL_ID)).thenReturn(row);

        assertThatThrownBy(() -> service.getMine(APPLICANT_ID, APPEAL_ID))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND));
    }

    @Test
    void missingAppealIsNotFound() {
        when(appealMapper.selectById(APPEAL_ID)).thenReturn(null);

        assertThatThrownBy(() -> service.getMine(APPLICANT_ID, APPEAL_ID))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND));
    }

    // ===== ⑧ 撤回非 PENDING 409 =====

    @Test
    void withdrawOnHandledAppealIsStateNotAllowed() {
        Appeal row = new Appeal();
        row.setId(APPEAL_ID);
        row.setApplicantId(APPLICANT_ID);
        row.setStatus("APPROVED");
        when(appealMapper.selectById(APPEAL_ID)).thenReturn(row);
        when(appealMapper.withdraw(eq(APPEAL_ID), eq(APPLICANT_ID), anyString(), any())).thenReturn(0);

        assertThatThrownBy(() -> service.withdraw(APPLICANT_ID, APPEAL_ID))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));
    }

    @Test
    void withdrawSucceedsForOwnPendingAppeal() {
        Appeal pending = new Appeal();
        pending.setId(APPEAL_ID);
        pending.setApplicantId(APPLICANT_ID);
        pending.setStatus("PENDING");
        Appeal withdrawn = new Appeal();
        withdrawn.setId(APPEAL_ID);
        withdrawn.setApplicantId(APPLICANT_ID);
        withdrawn.setStatus("WITHDRAWN");
        when(appealMapper.selectById(APPEAL_ID)).thenReturn(pending, withdrawn);
        when(appealMapper.withdraw(eq(APPEAL_ID), eq(APPLICANT_ID), anyString(), any())).thenReturn(1);

        assertThat(service.withdraw(APPLICANT_ID, APPEAL_ID).status()).isEqualTo("WITHDRAWN");
    }

    // ===== 注销收敛幂等 =====

    @Test
    void purgeUserPendingAppealsReturnsAffectedRows() {
        when(appealMapper.purgePendingByUser(eq(APPLICANT_ID), anyString(), any())).thenReturn(3);

        assertThat(service.purgeUserPendingAppeals(APPLICANT_ID)).isEqualTo(3);
        // 幂等：第二次 0 行
        when(appealMapper.purgePendingByUser(eq(APPLICANT_ID), anyString(), any())).thenReturn(0);
        assertThat(service.purgeUserPendingAppeals(APPLICANT_ID)).isZero();
    }

    // ===== 封禁申诉进度：最多 5 条 =====

    @Test
    void banStatusVerifiesCredentialsThenReadsOwnAppeals() {
        when(userFacade.verifyBannedCredentials(any(BannedAccountVerifyRequest.class)))
                .thenReturn(new BannedAccountSnapshot(APPLICANT_ID, LocalDateTime.now().plusDays(1), "刷屏"));
        when(appealMapper.selectPage(any(), any())).thenAnswer(invocation -> {
            com.baomidou.mybatisplus.extension.plugins.pagination.Page<Appeal> page =
                    invocation.getArgument(0);
            page.setRecords(List.of());
            return page;
        });

        assertThat(service.listBanAppeals("1.2.3.4", "UA",
                new com.stellarloft.governance.dto.BanAppealStatusRequest("alice", "pwd"))).isEmpty();
        verify(userFacade).verifyBannedCredentials(any(BannedAccountVerifyRequest.class));
    }
}
