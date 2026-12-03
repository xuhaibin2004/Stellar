package com.stellarloft.governance.domain.service;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.governance.client.UserFacade;
import com.stellarloft.governance.entity.Appeal;
import com.stellarloft.identity.api.UserPunishmentSnapshot;
import com.stellarloft.moderation.api.ModerationTargetHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link AppealRestorer} 的分派表逐行验证（Mockito）。
 *
 * <p>重点覆盖三件容易写错的事：
 * <ol>
 *   <li>{@code ALREADY_RESTORED} 分支必须<b>零远端调用</b>（跳过 unban / unmute / applyFlag）；</li>
 *   <li>{@code CONTENT_REJECT} 必须真的调到 handler 的 {@code approveRejected}，
 *       而不是命中接口默认实现抛 10001（治理侧 Feign 代理漏覆写时的典型事故）；</li>
 *   <li>{@code adminRef} 抛 20004 时降级为 {@code MANUAL_REQUIRED}，<b>不</b>抛异常回退。</li>
 * </ol>
 */
class AppealRestorerTest {

    private static final long OPERATOR_ID = 7L;
    private static final long APPLICANT_ID = 100L;
    private static final long TARGET_ID = 999L;

    /** 固定时钟：2026-03-01T12:00 +08:00 */
    private static final Clock FIXED_CLOCK = Clock.fixed(
            Instant.parse("2026-03-01T04:00:00Z"), ZoneId.of("Asia/Shanghai"));

    private static final LocalDateTime NOW = LocalDateTime.now(FIXED_CLOCK);

    private UserFacade userFacade;
    private ModerationTargetRegistry registry;
    private ModerationTargetHandler handler;
    private AppealRestorer restorer;

    @BeforeEach
    void setUp() {
        userFacade = mock(UserFacade.class);
        registry = mock(ModerationTargetRegistry.class);
        handler = mock(ModerationTargetHandler.class);
        restorer = new AppealRestorer(userFacade, registry, FIXED_CLOCK);
    }

    private Appeal appeal(String appealType, String targetType, Long targetId) {
        Appeal appeal = new Appeal();
        appeal.setId(1L);
        appeal.setApplicantId(APPLICANT_ID);
        appeal.setAppealType(appealType);
        appeal.setTargetType(targetType);
        appeal.setTargetId(targetId);
        appeal.setStatus(AppealStatus.PROCESSING);
        return appeal;
    }

    private void stubContentHandler(String targetType) {
        when(registry.of(targetType)).thenReturn(handler);
    }

    private ModerationTargetHandler.AdminTargetRef ref(String status) {
        return new ModerationTargetHandler.AdminTargetRef(TARGET_ID, APPLICANT_ID, "标题", status,
                false, false, false, null);
    }

    // ===== USER_BAN =====

    @Test
    void userBanStillBannedIsUnbanned() {
        when(userFacade.punishmentStatus(APPLICANT_ID))
                .thenReturn(new UserPunishmentSnapshot(APPLICANT_ID, "BANNED", NOW.plusDays(3), null, "刷屏"));

        String result = restorer.restore(OPERATOR_ID, appeal(AppealType.USER_BAN, "USER", APPLICANT_ID));

        assertThat(result).isEqualTo(RestorationStatus.RESTORED);
        verify(userFacade).unban(OPERATOR_ID, APPLICANT_ID);
    }

    @Test
    void userBanAlreadyLiftedSkipsUnban() {
        when(userFacade.punishmentStatus(APPLICANT_ID))
                .thenReturn(new UserPunishmentSnapshot(APPLICANT_ID, "ACTIVE", null, null, "刷屏"));

        String result = restorer.restore(OPERATOR_ID, appeal(AppealType.USER_BAN, "USER", APPLICANT_ID));

        assertThat(result).isEqualTo(RestorationStatus.ALREADY_RESTORED);
        verify(userFacade, never()).unban(anyLong(), anyLong());
    }

    /**
     * DISABLED（停用 / 注销冻结）不是「已解封」：返 ALREADY_RESTORED 会给用户发
     * 「账号相关状态已恢复，现可正常登录」的错误承诺。
     */
    @Test
    void userBanDisabledIsManualRequired() {
        when(userFacade.punishmentStatus(APPLICANT_ID))
                .thenReturn(new UserPunishmentSnapshot(APPLICANT_ID, "DISABLED", null, null, "刷屏"));

        String result = restorer.restore(OPERATOR_ID, appeal(AppealType.USER_BAN, "USER", APPLICANT_ID));

        assertThat(result).isEqualTo(RestorationStatus.MANUAL_REQUIRED);
        verify(userFacade, never()).unban(anyLong(), anyLong());
    }

    // ===== USER_MUTE =====

    @Test
    void userMuteStillMutedIsUnmuted() {
        when(userFacade.punishmentStatus(APPLICANT_ID))
                .thenReturn(new UserPunishmentSnapshot(APPLICANT_ID, "ACTIVE", null, NOW.plusHours(2), "引战"));

        String result = restorer.restore(OPERATOR_ID, appeal(AppealType.USER_MUTE, "USER", APPLICANT_ID));

        assertThat(result).isEqualTo(RestorationStatus.RESTORED);
        verify(userFacade).unmute(OPERATOR_ID, APPLICANT_ID);
    }

    @Test
    void userMuteExpiredSkipsUnmute() {
        when(userFacade.punishmentStatus(APPLICANT_ID))
                .thenReturn(new UserPunishmentSnapshot(APPLICANT_ID, "ACTIVE", null, NOW.minusMinutes(1), "引战"));

        String result = restorer.restore(OPERATOR_ID, appeal(AppealType.USER_MUTE, "USER", APPLICANT_ID));

        assertThat(result).isEqualTo(RestorationStatus.ALREADY_RESTORED);
        verify(userFacade, never()).unmute(anyLong(), anyLong());
    }

    @Test
    void userMuteWithoutMutedUntilSkipsUnmute() {
        when(userFacade.punishmentStatus(APPLICANT_ID))
                .thenReturn(new UserPunishmentSnapshot(APPLICANT_ID, "ACTIVE", null, null, null));

        String result = restorer.restore(OPERATOR_ID, appeal(AppealType.USER_MUTE, "USER", APPLICANT_ID));

        assertThat(result).isEqualTo(RestorationStatus.ALREADY_RESTORED);
        verify(userFacade, never()).unmute(anyLong(), anyLong());
    }

    /**
     * ban() / disableUser() 会清空 muted_until，「无禁言」只是副作用。
     * 非 ACTIVE 时返 ALREADY_RESTORED 会把「账号仍被封」误报成「禁言已解除」。
     */
    @Test
    void userMuteBannedIsManualRequired() {
        when(userFacade.punishmentStatus(APPLICANT_ID))
                .thenReturn(new UserPunishmentSnapshot(APPLICANT_ID, "BANNED", NOW.plusDays(3), null, "引战"));

        String result = restorer.restore(OPERATOR_ID, appeal(AppealType.USER_MUTE, "USER", APPLICANT_ID));

        assertThat(result).isEqualTo(RestorationStatus.MANUAL_REQUIRED);
        verify(userFacade, never()).unmute(anyLong(), anyLong());
    }

    // ===== CONTENT_HIDE =====

    @Test
    void contentHideHiddenIsRestoredByClearingFlag() {
        stubContentHandler("POST");
        when(handler.adminRef(TARGET_ID)).thenReturn(ref("HIDDEN"));

        String result = restorer.restore(OPERATOR_ID, appeal(AppealType.CONTENT_HIDE, "POST", TARGET_ID));

        assertThat(result).isEqualTo(RestorationStatus.RESTORED);
        verify(handler).applyFlag(TARGET_ID, ModerationTargetHandler.Flag.HIDE, false);
    }

    @Test
    void contentHideAlreadyPublishedSkipsFlagChange() {
        stubContentHandler("POST");
        when(handler.adminRef(TARGET_ID)).thenReturn(ref("PUBLISHED"));

        String result = restorer.restore(OPERATOR_ID, appeal(AppealType.CONTENT_HIDE, "POST", TARGET_ID));

        assertThat(result).isEqualTo(RestorationStatus.ALREADY_RESTORED);
        verify(handler, never()).applyFlag(anyLong(), any(), eq(false));
    }

    /** DRAFT / PENDING / REJECTED 不是「已恢复公开」，误标会向用户谎报内容已恢复 */
    @Test
    void contentHideDraftIsManualRequired() {
        stubContentHandler("POST");
        when(handler.adminRef(TARGET_ID)).thenReturn(ref("DRAFT"));

        String result = restorer.restore(OPERATOR_ID, appeal(AppealType.CONTENT_HIDE, "POST", TARGET_ID));

        assertThat(result).isEqualTo(RestorationStatus.MANUAL_REQUIRED);
        verify(handler, never()).applyFlag(anyLong(), any(), eq(false));
    }

    @Test
    void contentHideTargetGoneDowngradesToManualRequired() {
        stubContentHandler("POST");
        when(handler.adminRef(TARGET_ID)).thenThrow(new BizException(ErrorCode.NOT_FOUND, "内容不存在"));

        String result = restorer.restore(OPERATOR_ID, appeal(AppealType.CONTENT_HIDE, "POST", TARGET_ID));

        assertThat(result).isEqualTo(RestorationStatus.MANUAL_REQUIRED);
        verify(handler, never()).applyFlag(anyLong(), any(), eq(false));
    }

    // ===== CONTENT_REJECT =====

    @Test
    void contentRejectRejectedCallsApproveRejected() {
        stubContentHandler("ANSWER");
        when(handler.adminRef(TARGET_ID)).thenReturn(ref("REJECTED"));
        when(handler.approveRejected(TARGET_ID)).thenReturn(ref("PUBLISHED"));

        String result = restorer.restore(OPERATOR_ID, appeal(AppealType.CONTENT_REJECT, "ANSWER", TARGET_ID));

        assertThat(result).isEqualTo(RestorationStatus.RESTORED);
        // 必须真的调到 handler 的 approveRejected（漏覆写会命中默认实现抛 10001）
        verify(handler).approveRejected(TARGET_ID);
    }

    @Test
    void contentRejectAlreadyPublishedSkipsApproveRejected() {
        stubContentHandler("QUESTION");
        when(handler.adminRef(TARGET_ID)).thenReturn(ref("PUBLISHED"));

        String result = restorer.restore(OPERATOR_ID, appeal(AppealType.CONTENT_REJECT, "QUESTION", TARGET_ID));

        assertThat(result).isEqualTo(RestorationStatus.ALREADY_RESTORED);
        verify(handler, never()).approveRejected(anyLong());
    }

    @Test
    void contentRejectTargetGoneDowngradesToManualRequired() {
        stubContentHandler("QUESTION");
        when(handler.adminRef(TARGET_ID)).thenThrow(new BizException(ErrorCode.NOT_FOUND, "问题不存在"));

        String result = restorer.restore(OPERATOR_ID, appeal(AppealType.CONTENT_REJECT, "QUESTION", TARGET_ID));

        assertThat(result).isEqualTo(RestorationStatus.MANUAL_REQUIRED);
        verify(handler, never()).approveRejected(anyLong());
    }

    @Test
    void contentRejectUnexpectedStatusDowngradesToManualRequired() {
        stubContentHandler("POST");
        when(handler.adminRef(TARGET_ID)).thenReturn(ref("DRAFT"));

        String result = restorer.restore(OPERATOR_ID, appeal(AppealType.CONTENT_REJECT, "POST", TARGET_ID));

        assertThat(result).isEqualTo(RestorationStatus.MANUAL_REQUIRED);
        verify(handler, never()).approveRejected(anyLong());
    }

    // ===== CONTENT_DELETE =====

    @Test
    void contentDeleteNeverCallsRemote() {
        String result = restorer.restore(OPERATOR_ID, appeal(AppealType.CONTENT_DELETE, "COMMENT", TARGET_ID));

        assertThat(result).isEqualTo(RestorationStatus.MANUAL_REQUIRED);
        verify(registry, never()).of(any());
        verify(userFacade, never()).punishmentStatus(anyLong());
    }

    // ===== 远端故障必须上抛（由调用方回退 PENDING） =====

    @Test
    void remoteFailurePropagatesInsteadOfReturningFailed() {
        when(userFacade.punishmentStatus(APPLICANT_ID))
                .thenThrow(new BizException(ErrorCode.INTERNAL_ERROR, "身份服务不可用"));

        assertThatThrownBy(() -> restorer.restore(OPERATOR_ID, appeal(AppealType.USER_BAN, "USER", APPLICANT_ID)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo(ErrorCode.INTERNAL_ERROR));
    }

    @Test
    void unknownAppealTypeIsRejected() {
        assertThatThrownBy(() -> restorer.restore(OPERATOR_ID, appeal("UNKNOWN", "POST", TARGET_ID)))
                .isInstanceOf(BizException.class);
    }
}
