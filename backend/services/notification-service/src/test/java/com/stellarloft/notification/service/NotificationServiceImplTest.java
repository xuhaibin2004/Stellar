package com.stellarloft.notification.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.stellarloft.common.api.BizException;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.content.event.MentionEvent;
import com.stellarloft.content.event.PostLikedEvent;
import com.stellarloft.governance.event.AccountPunishedEvent;
import com.stellarloft.governance.event.AppealResolvedEvent;
import com.stellarloft.governance.event.ContentModeratedEvent;
import com.stellarloft.governance.event.ContentReviewedEvent;
import com.stellarloft.governance.event.ReportResolvedEvent;
import com.stellarloft.identity.api.BlockPair;
import com.stellarloft.identity.api.UserBrief;
import com.stellarloft.identity.event.AccountPunishmentLiftedEvent;
import com.stellarloft.identity.event.BadgeAwardedEvent;
import com.stellarloft.identity.event.UserBlockedEvent;
import com.stellarloft.identity.event.UserFollowedEvent;
import com.stellarloft.notification.client.BlockFeignFacade;
import com.stellarloft.notification.client.UserFacade;
import com.stellarloft.notification.entity.Notification;
import com.stellarloft.notification.map.NotificationMapper;
import com.stellarloft.notification.service.impl.NotificationServiceImpl;
import com.stellarloft.notification.vo.NotificationResponse;
import io.micrometer.core.instrument.Metrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class NotificationServiceImplTest {

    @BeforeAll
    static void initEntityMetadata() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, Notification.class);
    }

    private NotificationMapper notificationMapper;
    private UserFacade userFacade;
    private BlockFeignFacade blockFacade;
    private NotificationPreferenceService preferenceService;
    private NotificationServiceImpl service;
    private SimpleMeterRegistry meterRegistry;

    @BeforeEach
    void setUp() {
        notificationMapper = mock(NotificationMapper.class);
        userFacade = mock(UserFacade.class);
        blockFacade = mock(BlockFeignFacade.class);
        preferenceService = mock(NotificationPreferenceService.class);
        service = new NotificationServiceImpl(notificationMapper, userFacade, blockFacade, preferenceService);
        when(preferenceService.isEnabled(anyLong(), anyString())).thenReturn(true);
        when(userFacade.requireBriefs(List.of(2L)))
                .thenReturn(Map.of(2L, new UserBrief(2L, "bob", "Bob", null, "USER")));
        when(blockFacade.findBlockedPairs(any())).thenReturn(Set.of());
        meterRegistry = new SimpleMeterRegistry();
        Metrics.addRegistry(meterRegistry);
    }

    @AfterEach
    void tearDown() {
        Metrics.removeRegistry(meterRegistry);
        meterRegistry.close();
    }

    @Test
    void setsDedupeKeyAndReturnsNullOnConcurrentDuplicateKey() {
        when(notificationMapper.selectCount(any())).thenReturn(0L);
        doThrow(new DuplicateKeyException("uk_notification_dedupe"))
                .when(notificationMapper).insert(any(Notification.class));

        NotificationResponse resp = service.onPostLiked(new PostLikedEvent(100L, "Hello", 1L, 2L));

        assertThat(resp).isNull();
        ArgumentCaptor<Notification> captor = ArgumentCaptor.forClass(Notification.class);
        verify(notificationMapper).insert(captor.capture());
        assertThat(captor.getValue().getDedupeKey())
                .isEqualTo("1:2:LIKE_POST:100:-:-:-:-:-");
    }

    @Test
    void leavesDedupeKeyNullForNonDeduplicatedNotifications() {
        stubInsert();

        NotificationResponse resp = service.onReportResolved(
                new ReportResolvedEvent(77L, 1L, 2L, true, "Target"));

        assertThat(resp).isNotNull();
        ArgumentCaptor<Notification> captor = ArgumentCaptor.forClass(Notification.class);
        verify(notificationMapper).insert(captor.capture());
        assertThat(captor.getValue().getDedupeKey()).isNull();
    }

    @Test
    void identityFailurePropagatesSoInboxRollsBackAndOutboxRetries() {
        when(userFacade.requireBriefs(List.of(2L)))
                .thenThrow(new BizException(ErrorCode.INTERNAL_ERROR, "identity unavailable"));

        assertThatThrownBy(() -> service.onPostLiked(new PostLikedEvent(100L, "Hello", 1L, 2L)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo(ErrorCode.INTERNAL_ERROR));

        verify(notificationMapper, never()).insert(any(Notification.class));
        verifyNoInteractions(blockFacade);
    }

    @Test
    void missingActorPropagatesInsteadOfDroppingNotification() {
        when(userFacade.requireBriefs(List.of(2L))).thenReturn(Map.of());

        assertThatThrownBy(() -> service.onPostLiked(new PostLikedEvent(100L, "Hello", 1L, 2L)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo(ErrorCode.INTERNAL_ERROR));

        verify(notificationMapper, never()).insert(any(Notification.class));
    }

    @Test
    void nullActorOnUserNotificationIsRetryableButSystemNotificationIsAllowed() {
        assertThatThrownBy(() -> service.onPostLiked(new PostLikedEvent(100L, "Hello", 1L, null)))
                .isInstanceOf(BizException.class);
        verifyNoInteractions(userFacade);

        stubInsert();
        assertThat(service.onBadgeAwarded(new BadgeAwardedEvent(1L, "FIRST", "First", null))).isNotNull();
        verify(notificationMapper).insert(any(Notification.class));
        verifyNoInteractions(blockFacade);
    }

    @Test
    void blockedRecipientActorWritesNothing() {
        // persist 把「接收者拉黑触发者」与「触发者拉黑接收者」作为同一次查询提交
        BlockPair recipientBlocksActor = new BlockPair(1L, 2L);
        when(blockFacade.findBlockedPairs(any())).thenReturn(Set.of(recipientBlocksActor));

        assertThat(service.onPostLiked(new PostLikedEvent(100L, "Hello", 1L, 2L))).isNull();

        ArgumentCaptor<List<BlockPair>> queried = ArgumentCaptor.captor();
        verify(blockFacade).findBlockedPairs(queried.capture());
        assertThat(queried.getValue()).containsExactlyInAnyOrder(
                new BlockPair(1L, 2L), new BlockPair(2L, 1L));
        verify(notificationMapper, never()).insert(any(Notification.class));
        assertThat(intercepted("by_target")).isEqualTo(1.0);
    }

    @Test
    void actorBlockingRecipientAlsoWritesNothing() {
        // 反向拉黑同样不能产生通知：只查 recipient -> actor 会漏掉这一半
        BlockPair actorBlocksRecipient = new BlockPair(2L, 1L);
        when(blockFacade.findBlockedPairs(any())).thenReturn(Set.of(actorBlocksRecipient));

        assertThat(service.onPostLiked(new PostLikedEvent(100L, "Hello", 1L, 2L))).isNull();

        verify(notificationMapper, never()).insert(any(Notification.class));
        assertThat(intercepted("by_actor")).isEqualTo(1.0);
    }

    // ===== 申诉结果通知（申诉系统） =====

    @Test
    void appealResolvedPersistsTypeAndContentForRestoredStatus() {
        stubInsert();

        NotificationResponse resp = service.onAppealResolved(new AppealResolvedEvent(88L, 1L, 2L,
                "CONTENT_HIDE", "POST", 100L, null, "标题", true, "同意恢复", "RESTORED"));

        assertThat(resp).isNotNull();
        ArgumentCaptor<Notification> captor = ArgumentCaptor.forClass(Notification.class);
        verify(notificationMapper).insert(captor.capture());
        assertThat(captor.getValue().getType()).isEqualTo(Notification.TYPE_APPEAL_RESOLVED);
        assertThat(captor.getValue().getContent()).contains("内容隐藏").contains("已恢复");
        // 无业务目标列：跳转固定 /appeals/mine
        assertThat(captor.getValue().getPostId()).isNull();
    }

    @Test
    void appealResolvedRejectContentCarriesHandleNote() {
        stubInsert();

        service.onAppealResolved(new AppealResolvedEvent(88L, 1L, 2L, "USER_MUTE", "USER", 1L,
                null, "账号处罚", false, "证据不足", "NONE"));

        ArgumentCaptor<Notification> captor = ArgumentCaptor.forClass(Notification.class);
        verify(notificationMapper).insert(captor.capture());
        assertThat(captor.getValue().getContent()).contains("未通过").contains("证据不足");
    }

    @Test
    void appealResolvedManualRequiredTellsUserToRepublish() {
        stubInsert();

        service.onAppealResolved(new AppealResolvedEvent(88L, 1L, 2L, "CONTENT_DELETE", "COMMENT", 100L,
                null, "已删", true, null, "MANUAL_REQUIRED"));

        ArgumentCaptor<Notification> captor = ArgumentCaptor.forClass(Notification.class);
        verify(notificationMapper).insert(captor.capture());
        assertThat(captor.getValue().getContent()).contains("重新发布");
    }

    /** 拉黑豁免：用户拉黑审理人后仍然必须收到申诉结果（与 REPORT_RESULT 同性质） */
    @Test
    void appealResolvedIsExemptFromBlockFilter() {
        stubInsert();
        when(blockFacade.findBlockedPairs(any())).thenReturn(Set.of(new BlockPair(1L, 2L)));

        NotificationResponse resp = service.onAppealResolved(new AppealResolvedEvent(88L, 1L, 2L,
                "USER_BAN", "USER", 1L, null, "账号处罚", true, null, "RESTORED"));

        assertThat(resp).isNotNull();
        verify(notificationMapper).insert(any(Notification.class));
        // 豁免后根本不应发起拉黑查询
        verifyNoInteractions(blockFacade);
    }

    // ===== 拉黑后清理历史未读社交通知 =====

    @Test
    void onUserBlockedMarksMatchedUnreadRowsAndReturnsDistinctRecipients() {
        when(notificationMapper.selectList(any())).thenReturn(List.of(
                notificationRow(3L), notificationRow(3L), notificationRow(9L)));
        when(notificationMapper.update(any(), any())).thenReturn(3);

        List<Long> recipients = service.onUserBlocked(new UserBlockedEvent(3L, 9L));

        assertThat(recipients).containsExactly(3L, 9L);
        ArgumentCaptor<LambdaQueryWrapper<Notification>> query =
                ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(notificationMapper).selectList(query.capture());
        String querySql = query.getValue().getSqlSegment();
        assertThat(querySql)
                .contains("is_read")
                .contains("NOT IN")
                .contains("recipient_id")
                .contains("actor_id")
                .contains("OR");
        assertThat(query.getValue().getParamNameValuePairs().values())
                .contains(3L, 9L);
        verify(notificationMapper).update(any(), any());
    }

    @Test
    void onUserBlockedReturnsEmptyWithoutUpdateWhenNoUnreadSocialRowsMatch() {
        when(notificationMapper.selectList(any())).thenReturn(List.of());

        assertThat(service.onUserBlocked(new UserBlockedEvent(3L, 9L))).isEmpty();

        verify(notificationMapper, never()).update(any(), any());
    }

    @Test
    void onUserBlockedReturnsEmptyWhenUpdateAffectsNoRows() {
        when(notificationMapper.selectList(any())).thenReturn(List.of(notificationRow(3L)));
        when(notificationMapper.update(any(), any())).thenReturn(0);

        assertThat(service.onUserBlocked(new UserBlockedEvent(3L, 9L))).isEmpty();
    }

    @Test
    void onUserBlockedShortCircuitsInvalidEvents() {
        assertThat(service.onUserBlocked(null)).isEmpty();
        assertThat(service.onUserBlocked(new UserBlockedEvent(null, 9L))).isEmpty();
        assertThat(service.onUserBlocked(new UserBlockedEvent(3L, null))).isEmpty();
        assertThat(service.onUserBlocked(new UserBlockedEvent(3L, 3L))).isEmpty();

        verifyNoInteractions(notificationMapper);
    }

    // ===== 到期自动解封 / 解禁 =====

    @Test
    void automaticUnbanWritesNotificationWithoutActorLookupOrBlockQuery() {
        stubLiftedInsert(Notification.TYPE_ACCOUNT_UNBANNED);
        LocalDateTime liftedAt = LocalDateTime.of(2026, 11, 26, 12, 0);

        NotificationResponse resp = service.onAccountPunishmentLifted(
                new AccountPunishmentLiftedEvent(1L, true, true, liftedAt));

        assertThat(resp).isNotNull();
        assertThat(resp.type()).isEqualTo(Notification.TYPE_ACCOUNT_UNBANNED);
        ArgumentCaptor<Notification> captor = ArgumentCaptor.forClass(Notification.class);
        verify(notificationMapper).insert(captor.capture());
        Notification saved = captor.getValue();
        assertThat(saved.getActorId()).isNull();
        assertThat(saved.getContent()).contains("封禁").contains("2026-11-26 12:00").contains("恢复正常使用");
        // 去重键必须为空：多次封禁各自到期都要通知，幂等靠 InboxGuard 的 event_id
        assertThat(saved.getDedupeKey()).isNull();
        // actorId 为 null 时绝不能走 findActor（那里会抛 500 让 Outbox 一路重试到 FAILED），
        // 也不做拉黑查询（没有触发者）
        verify(userFacade, never()).requireBriefs(any());
        verifyNoInteractions(blockFacade);
    }

    @Test
    void automaticUnmuteUsesUnmuteWording() {
        stubLiftedInsert(Notification.TYPE_ACCOUNT_UNMUTED);

        service.onAccountPunishmentLifted(
                new AccountPunishmentLiftedEvent(1L, false, true, LocalDateTime.of(2026, 11, 26, 12, 0)));

        ArgumentCaptor<Notification> captor = ArgumentCaptor.forClass(Notification.class);
        verify(notificationMapper).insert(captor.capture());
        assertThat(captor.getValue().getType()).isEqualTo(Notification.TYPE_ACCOUNT_UNMUTED);
        assertThat(captor.getValue().getContent()).contains("禁言").contains("恢复发言权限");
    }

    @Test
    void manualLiftUsesManualWordingAndOmitsTheDeadline() {
        stubLiftedInsert(Notification.TYPE_ACCOUNT_UNBANNED);

        service.onAccountPunishmentLifted(new AccountPunishmentLiftedEvent(1L, true, false, null));

        ArgumentCaptor<Notification> captor = ArgumentCaptor.forClass(Notification.class);
        verify(notificationMapper).insert(captor.capture());
        assertThat(captor.getValue().getContent())
                .isEqualTo("你的账号已被解除封禁，现已恢复正常使用");
    }

    @Test
    void liftedNotificationWithoutRecipientIsIgnored() {
        assertThat(service.onAccountPunishmentLifted(
                new AccountPunishmentLiftedEvent(null, true, true, LocalDateTime.now()))).isNull();
        assertThat(service.onAccountPunishmentLifted(null)).isNull();

        verifyNoInteractions(notificationMapper, userFacade, blockFacade);
    }

    @Test
    void listKeepsFailOpenActorLookup() {        Notification row = new Notification();
        row.setId(9L);
        row.setRecipientId(1L);
        row.setActorId(2L);
        row.setType(Notification.TYPE_SYSTEM);
        row.setContent("system");
        Page<Notification> page = new Page<>(1, 10);
        page.setRecords(List.of(row));
        page.setTotal(1);
        when(notificationMapper.selectPage(any(), any())).thenReturn(page);
        when(notificationMapper.selectCount(any())).thenReturn(0L);
        when(userFacade.findBriefs(List.of(2L))).thenReturn(Map.of());

        assertThat(service.list(1L, 1, 10, false).list()).hasSize(1);

        verify(userFacade).findBriefs(List.of(2L));
        verify(userFacade, never()).requireBriefs(any());
    }

    // ===== 治理 / 安全通知豁免拉黑过滤 =====

    @Test
    void reportResultIgnoresBlockRelationSoUsersCannotSilenceModeration() {
        // 用户预先拉黑版主：举报结果仍必须送达，否则用户能靠拉黑让处罚「消失」
        when(blockFacade.findBlockedPairs(any())).thenReturn(Set.of(new BlockPair(1L, 2L)));
        stubInsert();

        assertThat(service.onReportResolved(
                new ReportResolvedEvent(77L, 1L, 2L, true, "Target"))).isNotNull();

        verifyNoInteractions(blockFacade);
        verify(notificationMapper).insert(any(Notification.class));
    }

    @Test
    void contentModeratedIgnoresBlockRelation() {
        when(blockFacade.findBlockedPairs(any())).thenReturn(Set.of(new BlockPair(2L, 1L)));
        stubInsert();

        assertThat(service.onContentModerated(new ContentModeratedEvent(
                1L, 2L, "POST", 100L, null, null, null, null, null, "Title", "HIDDEN")))
                .isNotNull();

        verifyNoInteractions(blockFacade);
    }

    @Test
    void accountPunishedIgnoresBlockRelation() {
        when(blockFacade.findBlockedPairs(any())).thenReturn(Set.of(new BlockPair(1L, 2L)));
        stubInsert();

        assertThat(service.onAccountPunished(new AccountPunishedEvent(
                1L, 2L, true, null, "spam"))).isNotNull();

        verifyNoInteractions(blockFacade);
    }

    @Test
    void socialNotificationsStillFilteredEvenWithActorPresent() {
        // 反向确认豁免名单没有放得过宽：普通社交通知仍双向拦截
        when(blockFacade.findBlockedPairs(any())).thenReturn(Set.of(new BlockPair(2L, 1L)));

        assertThat(service.onUserFollowed(new UserFollowedEvent(2L, 1L))).isNull();

        verify(blockFacade).findBlockedPairs(any());
        verify(notificationMapper, never()).insert(any(Notification.class));
    }

    @Test
    void contentReviewedIgnoresBlockRelationAndStillPersists() {
        // 审核结论的 actorId 恒为 null 且类型在豁免名单内：任何拉黑关系都不能吞掉审核结果
        when(blockFacade.findBlockedPairs(any())).thenReturn(Set.of(new BlockPair(1L, 2L)));
        stubInsert();

        assertThat(service.onContentReviewed(new ContentReviewedEvent(
                "POST", 100L, 1L, "Title", true, null, 100L, null, null))).isNotNull();

        ArgumentCaptor<Notification> captor = ArgumentCaptor.forClass(Notification.class);
        verify(notificationMapper).insert(captor.capture());
        assertThat(captor.getValue().getType()).isEqualTo(Notification.TYPE_CONTENT_REVIEWED);
        assertThat(captor.getValue().getActorId()).isNull();
        verifyNoInteractions(blockFacade);
    }

    @Test
    void mentionedNotificationIsFilteredByBlockRelationInBothDirections() {
        // @提醒是社交互动：触发者与接收者任一方向拉黑都不能落库
        when(blockFacade.findBlockedPairs(any())).thenReturn(Set.of(new BlockPair(2L, 1L)));
        MentionEvent event = new MentionEvent(2L, MentionEvent.TARGET_POST, 100L, null, null, null,
                "Title", List.of(1L));

        assertThat(service.onMentioned(event, 1L)).isNull();

        ArgumentCaptor<List<BlockPair>> queried = ArgumentCaptor.captor();
        verify(blockFacade).findBlockedPairs(queried.capture());
        assertThat(queried.getValue()).containsExactlyInAnyOrder(
                new BlockPair(1L, 2L), new BlockPair(2L, 1L));
        verify(notificationMapper, never()).insert(any(Notification.class));
    }

    @Test
    void mentionedNotificationPersistsWhenNoBlockRelationExists() {
        stubInsert();
        MentionEvent event = new MentionEvent(2L, MentionEvent.TARGET_POST, 100L, null, null, null,
                "Title", List.of(1L));

        assertThat(service.onMentioned(event, 1L)).isNotNull();

        verify(blockFacade).findBlockedPairs(any());
        verify(notificationMapper).insert(any(Notification.class));
    }

    private void stubInsert() {
        doAnswer(inv -> {
            Notification row = inv.getArgument(0);
            row.setId(555L);
            return 1;
        }).when(notificationMapper).insert(any(Notification.class));

        Notification saved = new Notification();
        saved.setId(555L);
        saved.setRecipientId(1L);
        saved.setActorId(2L);
        saved.setType(Notification.TYPE_REPORT_RESULT);
        saved.setContent("your report resolved");
        saved.setIsRead(0);
        saved.setCreatedAt(LocalDateTime.now());
        when(notificationMapper.selectById(555L)).thenReturn(saved);
    }

    private static Notification notificationRow(Long recipientId) {
        Notification row = new Notification();
        row.setRecipientId(recipientId);
        return row;
    }

    /** 解除通知的回读桩：类型由入参决定，actor 恒为空（系统行为） */
    private void stubLiftedInsert(String type) {
        doAnswer(inv -> {
            Notification row = inv.getArgument(0);
            row.setId(556L);
            return 1;
        }).when(notificationMapper).insert(any(Notification.class));

        Notification saved = new Notification();
        saved.setId(556L);
        saved.setRecipientId(1L);
        saved.setActorId(null);
        saved.setType(type);
        saved.setContent("lifted");
        saved.setIsRead(0);
        saved.setCreatedAt(LocalDateTime.now());
        when(notificationMapper.selectById(556L)).thenReturn(saved);
    }

    private double intercepted(String direction) {
        return meterRegistry.get("stellar.block.intercepted")
                .tag("service", "notification")
                .tag("scene", "notification_persist")
                .tag("direction", direction)
                .counter()
                .count();
    }
}
