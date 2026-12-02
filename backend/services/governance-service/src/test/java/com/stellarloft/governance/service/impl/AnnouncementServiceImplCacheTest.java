package com.stellarloft.governance.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.common.cache.InMemoryCacheStore;
import com.stellarloft.common.cache.JsonCache;
import com.stellarloft.governance.client.UserFacade;
import com.stellarloft.governance.converter.AnnouncementConverter;
import com.stellarloft.governance.dto.AnnouncementSaveRequest;
import com.stellarloft.governance.dto.AnnouncementScheduleRequest;
import com.stellarloft.governance.entity.Announcement;
import com.stellarloft.governance.entity.AnnouncementRead;
import com.stellarloft.governance.event.AnnouncementPopupEvent;
import com.stellarloft.governance.map.AnnouncementMapper;
import com.stellarloft.governance.map.AnnouncementReadMapper;
import com.stellarloft.governance.service.ModerationLogService;
import com.stellarloft.governance.vo.AnnouncementListItem;
import com.stellarloft.moderation.api.ModerationAction;
import com.stellarloft.moderation.api.SystemOperator;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 公告服务缓存纪律与状态机单测（Mockito 口径）：
 * 缓存只存游客骨架、登录用户已读态只在内存拼装；定时发布 / 撤销 / 到点发布的赢家审计与弹窗事件门控；
 * 已读 / 确认幂等。真实 SQL 语义见 {@link AnnouncementSqlTest}。
 */
class AnnouncementServiceImplCacheTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 30, 12, 0);
    private static final long OPERATOR_ID = 2L;
    private static final long USER_A = 7L;

    private static final Clock CLOCK = Clock.fixed(NOW.atZone(ZONE).toInstant(), ZONE);

    @BeforeAll
    static void initEntityTableInfo() {
        // 纯 Mockito JVM 没有 MP 启动流程：publish 的 LambdaUpdateWrapper 需要实体的列缓存（TableInfo），
        // 显式初始化，避免依赖其它测试类先跑（真实 SQL 与列缓存来自 AnnouncementSqlTest）
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), Announcement.class);
    }

    private final AnnouncementMapper mapper = mock(AnnouncementMapper.class);
    private final AnnouncementReadMapper readMapper = mock(AnnouncementReadMapper.class);
    private final ModerationLogService moderationLogService = mock(ModerationLogService.class);
    private final UserFacade userFacade = mock(UserFacade.class);
    private final ApplicationEventPublisher eventPublisher = mock(ApplicationEventPublisher.class);

    @Test
    void pagePublishedServesCachedPageWithoutQuery() {
        AnnouncementMapper mapper = mock(AnnouncementMapper.class);
        JsonCache cache = new JsonCache(new ObjectMapper(), new InMemoryCacheStore());
        PageResult<AnnouncementListItem> cached = new PageResult<>(List.of(), 0, 1, 10);
        cache.put(cache.versionedKey("ann:published", "1:10"), cached, Duration.ofMinutes(5));
        AnnouncementServiceImpl service = new AnnouncementServiceImpl(
                mapper, mock(AnnouncementReadMapper.class), mock(ModerationLogService.class),
                mock(UserFacade.class), cache, mock(ApplicationEventPublisher.class), CLOCK);

        PageResult<AnnouncementListItem> result = service.pagePublished(1, 10, null);

        assertThat(result).isEqualTo(cached);
        verifyNoInteractions(mapper);
    }

    @Test
    void publishInvalidatesPublishedAndLatestCachesAfterCommit() {
        JsonCache cache = mock(JsonCache.class);
        Announcement announcement = draftAnnouncement(1L);
        when(mapper.selectById(1L)).thenReturn(announcement);
        when(mapper.update(isNull(), any())).thenReturn(1);
        AnnouncementServiceImpl service = newService(cache);

        service.publish(OPERATOR_ID, 1L);

        verify(cache).bumpVersionAfterCommit("ann:published");
        verify(cache).bumpVersionAfterCommit("ann:latest");
    }

    @Test
    void publishAuditsActualOperatorInsteadOfCreator() {
        JsonCache cache = mock(JsonCache.class);
        ModerationLogService moderationLogService = mock(ModerationLogService.class);
        Announcement announcement = draftAnnouncement(1L);
        when(mapper.selectById(1L)).thenReturn(announcement);
        when(mapper.update(isNull(), any())).thenReturn(1);
        AnnouncementServiceImpl service = new AnnouncementServiceImpl(
                mapper, readMapper, moderationLogService, userFacade, cache, eventPublisher, CLOCK);

        service.publish(OPERATOR_ID, 1L);

        verify(moderationLogService).record(OPERATOR_ID, ModerationAction.ANNOUNCEMENT_PUBLISH,
                "ANNOUNCEMENT", 1L, "公告");
    }

    @Test
    void repeatedPublishDoesNotBumpAgain() {
        JsonCache cache = mock(JsonCache.class);
        Announcement announcement = draftAnnouncement(1L);
        announcement.setStatus(Announcement.STATUS_PUBLISHED);
        announcement.setPublishedAt(NOW.minusDays(1));
        when(mapper.selectById(1L)).thenReturn(announcement);
        AnnouncementServiceImpl service = newService(cache);

        service.publish(OPERATOR_ID, 1L);

        verify(cache, never()).bumpVersionAfterCommit(anyString());
        verify(eventPublisher, never()).publishEvent(any());
        assertThat(announcement.getPublishedAt()).isEqualTo(NOW.minusDays(1));
    }

    @Test
    void updateInvalidatesPublishedAndLatestCachesAfterCommit() {
        JsonCache cache = mock(JsonCache.class);
        Announcement announcement = draftAnnouncement(1L);
        announcement.setStatus(Announcement.STATUS_PUBLISHED);
        when(mapper.selectById(1L)).thenReturn(announcement);
        when(mapper.updateById(any(Announcement.class))).thenReturn(1);
        AnnouncementServiceImpl service = newService(cache);

        service.update(9L, 1L, new AnnouncementSaveRequest(
                "新标题", "正文内容", Announcement.LEVEL_NORMAL, false));

        verify(cache).bumpVersionAfterCommit("ann:published");
        verify(cache).bumpVersionAfterCommit("ann:latest");
    }

    @Test
    void archiveInvalidatesPublishedAndLatestCachesAfterCommit() {
        JsonCache cache = mock(JsonCache.class);
        Announcement announcement = draftAnnouncement(1L);
        announcement.setStatus(Announcement.STATUS_PUBLISHED);
        when(mapper.selectById(1L)).thenReturn(announcement);
        when(mapper.updateById(any(Announcement.class))).thenReturn(1);
        AnnouncementServiceImpl service = newService(cache);

        service.archive(OPERATOR_ID, 1L);

        verify(cache).bumpVersionAfterCommit("ann:published");
        verify(cache).bumpVersionAfterCommit("ann:latest");
    }

    @Test
    void deleteInvalidatesPublishedAndLatestCachesAfterCommit() {
        JsonCache cache = mock(JsonCache.class);
        Announcement announcement = draftAnnouncement(1L);
        announcement.setStatus(Announcement.STATUS_ARCHIVED);
        when(mapper.selectById(1L)).thenReturn(announcement);
        when(mapper.deleteById(1L)).thenReturn(1);
        AnnouncementServiceImpl service = newService(cache);

        service.delete(OPERATOR_ID, 1L);

        verify(cache).bumpVersionAfterCommit("ann:published");
        verify(cache).bumpVersionAfterCommit("ann:latest");
    }

    @Test
    void pagePublishedMergesReadStateInMemoryWithoutPollutingCache() {
        ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
        JsonCache cache = new JsonCache(objectMapper, new InMemoryCacheStore());
        Announcement first = draftAnnouncement(1L);
        first.setCreatedAt(NOW.minusDays(1));
        first.setPublishedAt(NOW.minusDays(1));
        Announcement second = draftAnnouncement(2L);
        second.setCreatedAt(NOW.minusDays(2));
        second.setPublishedAt(NOW.minusDays(2));
        // 游客骨架：isRead / acknowledged 恒 null
        PageResult<AnnouncementListItem> skeleton = new PageResult<>(
                List.of(AnnouncementConverter.toListItem(first), AnnouncementConverter.toListItem(second)),
                2, 1, 10);
        String cacheKey = cache.versionedKey("ann:published", "1:10");
        cache.put(cacheKey, skeleton, Duration.ofMinutes(5));
        AnnouncementRead read = new AnnouncementRead();
        read.setAnnouncementId(1L);
        read.setUserId(USER_A);
        read.setReadAt(NOW.minusHours(1));
        read.setAcknowledgedAt(NOW.minusHours(1));
        when(readMapper.findByUserAndAnnouncementIds(USER_A, List.of(1L, 2L))).thenReturn(List.of(read));
        AnnouncementServiceImpl service = newService(cache);

        PageResult<AnnouncementListItem> merged = service.pagePublished(1, 10, USER_A);

        // 登录用户态：读到记录的置 true，未读的显式 false（与游客的 null 相区分）
        assertThat(merged.list()).extracting(AnnouncementListItem::isRead).containsExactly(true, false);
        assertThat(merged.list()).extracting(AnnouncementListItem::acknowledged).containsExactly(true, false);
        assertThat(merged.total()).isEqualTo(2);
        assertThat(merged.page()).isEqualTo(1);
        assertThat(merged.pageSize()).isEqualTo(10);
        // 合并结果不写回缓存：同一版本键读回的仍是游客骨架
        PageResult<AnnouncementListItem> cached = cache.get(cacheKey,
                new TypeReference<PageResult<AnnouncementListItem>>() {
                }).orElseThrow();
        assertThat(cached.list()).extracting(AnnouncementListItem::isRead).containsExactly(null, null);
        assertThat(cached.list()).extracting(AnnouncementListItem::acknowledged).containsExactly(null, null);
    }

    @Test
    void scheduleRejectsTimeWithinThirtySeconds() {
        AnnouncementServiceImpl service = newService(mock(JsonCache.class));

        assertThatThrownBy(() -> service.schedule(OPERATOR_ID, 1L,
                new AnnouncementScheduleRequest(NOW.plusSeconds(30))))
                .isInstanceOf(BizException.class)
                .hasMessage("定时发布时间需晚于当前时间 30 秒以上")
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));
        verifyNoInteractions(mapper, moderationLogService);
    }

    @Test
    void scheduleRejectsPublishedAnnouncement() {
        Announcement announcement = draftAnnouncement(1L);
        announcement.setStatus(Announcement.STATUS_PUBLISHED);
        when(mapper.selectById(1L)).thenReturn(announcement);
        AnnouncementServiceImpl service = newService(mock(JsonCache.class));

        assertThatThrownBy(() -> service.schedule(OPERATOR_ID, 1L,
                new AnnouncementScheduleRequest(NOW.plusHours(1))))
                .isInstanceOf(BizException.class)
                .hasMessage("已发布公告不可改为定时发布")
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));
        verify(mapper, never()).scheduleById(anyLong(), any());
    }

    @Test
    void scheduleMarksRowAndAuditsWithoutCacheBump() {
        JsonCache cache = mock(JsonCache.class);
        Announcement announcement = draftAnnouncement(1L);
        when(mapper.selectById(1L)).thenReturn(announcement);
        doAnswer(invocation -> {
            announcement.setStatus(Announcement.STATUS_SCHEDULED);
            announcement.setScheduledPublishAt(invocation.getArgument(1));
            return 1;
        }).when(mapper).scheduleById(eq(1L), any());
        AnnouncementServiceImpl service = newService(cache);

        var item = service.schedule(OPERATOR_ID, 1L, new AnnouncementScheduleRequest(NOW.plusHours(1)));

        assertThat(item.status()).isEqualTo(Announcement.STATUS_SCHEDULED);
        assertThat(item.scheduledPublishAt()).isEqualTo(NOW.plusHours(1));
        verify(moderationLogService).record(OPERATOR_ID, ModerationAction.ANNOUNCEMENT_SCHEDULE,
                "ANNOUNCEMENT", 1L, "公告");
        // 排期不影响公开列表（SCHEDULED 从不出现在公开结果），缓存版本不 bump
        verify(cache, never()).bumpVersionAfterCommit(anyString());
    }

    @Test
    void cancelScheduleRestoresDraftWithoutCacheBump() {
        JsonCache cache = mock(JsonCache.class);
        Announcement announcement = draftAnnouncement(1L);
        announcement.setStatus(Announcement.STATUS_SCHEDULED);
        announcement.setScheduledPublishAt(NOW.plusHours(1));
        when(mapper.selectById(1L)).thenReturn(announcement);
        doAnswer(invocation -> {
            announcement.setStatus(Announcement.STATUS_DRAFT);
            announcement.setScheduledPublishAt(null);
            return 1;
        }).when(mapper).cancelScheduleById(1L);
        AnnouncementServiceImpl service = newService(cache);

        var item = service.cancelSchedule(OPERATOR_ID, 1L);

        assertThat(item.status()).isEqualTo(Announcement.STATUS_DRAFT);
        assertThat(item.scheduledPublishAt()).isNull();
        verify(moderationLogService).record(OPERATOR_ID, ModerationAction.ANNOUNCEMENT_SCHEDULE_CANCEL,
                "ANNOUNCEMENT", 1L, "公告");
        verify(cache, never()).bumpVersionAfterCommit(anyString());
    }

    @Test
    void cancelScheduleConflictsWhenAutoPublishAlreadyWon() {
        when(mapper.cancelScheduleById(1L)).thenReturn(0);
        AnnouncementServiceImpl service = newService(mock(JsonCache.class));

        assertThatThrownBy(() -> service.cancelSchedule(OPERATOR_ID, 1L))
                .isInstanceOf(BizException.class)
                .hasMessage("公告已发布或不在排期中")
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));
        verifyNoInteractions(moderationLogService);
    }

    @Test
    void publishOfScheduledRowClearsScheduleForEarlyRelease() {
        JsonCache cache = mock(JsonCache.class);
        Announcement announcement = draftAnnouncement(1L);
        announcement.setStatus(Announcement.STATUS_SCHEDULED);
        announcement.setScheduledPublishAt(NOW.plusHours(2));
        when(mapper.selectById(1L)).thenReturn(announcement);
        when(mapper.update(isNull(), any())).thenReturn(1);
        AnnouncementServiceImpl service = newService(cache);

        service.publish(OPERATOR_ID, 1L);

        // 提前发布：状态发布、发布时间为当前、排期字段清空（显式条件更新写 NULL）
        assertThat(announcement.getStatus()).isEqualTo(Announcement.STATUS_PUBLISHED);
        assertThat(announcement.getPublishedAt()).isEqualTo(NOW);
        assertThat(announcement.getScheduledPublishAt()).isNull();
        verify(mapper).update(isNull(), any());
        verify(eventPublisher, never()).publishEvent(any());
        verify(cache).bumpVersionAfterCommit("ann:published");
        verify(cache).bumpVersionAfterCommit("ann:latest");
    }

    @Test
    void publishEmitsPopupEventForImportantForcePopup() {
        Announcement announcement = draftAnnouncement(1L);
        announcement.setLevel(Announcement.LEVEL_IMPORTANT);
        announcement.setForcePopup(1);
        announcement.setIsPinned(1);
        when(mapper.selectById(1L)).thenReturn(announcement);
        when(mapper.update(isNull(), any())).thenReturn(1);
        AnnouncementServiceImpl service = newService(mock(JsonCache.class));

        service.publish(OPERATOR_ID, 1L);

        ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
        verify(eventPublisher).publishEvent(events.capture());
        AnnouncementPopupEvent event = (AnnouncementPopupEvent) events.getValue();
        assertThat(event.announcementId()).isEqualTo(1L);
        assertThat(event.title()).isEqualTo("公告");
        assertThat(event.contentMarkdown()).isEqualTo("正文");
        assertThat(event.level()).isEqualTo(Announcement.LEVEL_IMPORTANT);
        assertThat(event.pinned()).isTrue();
        assertThat(event.publishedAt()).isEqualTo(NOW);
        assertThat(event.popupExpiresAt()).isNull();
    }

    @Test
    void publishSkipsPopupEventWhenWindowExpired() {
        Announcement announcement = draftAnnouncement(1L);
        announcement.setLevel(Announcement.LEVEL_IMPORTANT);
        announcement.setForcePopup(1);
        announcement.setPopupExpiresAt(NOW.minusMinutes(1));
        when(mapper.selectById(1L)).thenReturn(announcement);
        when(mapper.update(isNull(), any())).thenReturn(1);
        AnnouncementServiceImpl service = newService(mock(JsonCache.class));

        service.publish(OPERATOR_ID, 1L);

        verify(eventPublisher, never()).publishEvent(any());
    }

    @Test
    void publishSkipsPopupEventWhenForcePopupDisabled() {
        Announcement announcement = draftAnnouncement(1L);
        announcement.setForcePopup(0);
        when(mapper.selectById(1L)).thenReturn(announcement);
        when(mapper.update(isNull(), any())).thenReturn(1);
        AnnouncementServiceImpl service = newService(mock(JsonCache.class));

        service.publish(OPERATOR_ID, 1L);

        verify(eventPublisher, never()).publishEvent(any());
    }

    @Test
    void saveRejectsForcePopupOnNormalLevel() {
        Announcement announcement = draftAnnouncement(1L);
        when(mapper.selectById(1L)).thenReturn(announcement);
        AnnouncementServiceImpl service = newService(mock(JsonCache.class));

        assertThatThrownBy(() -> service.update(9L, 1L, new AnnouncementSaveRequest(
                "新标题", "正文内容", Announcement.LEVEL_NORMAL, false, true, null)))
                .isInstanceOf(BizException.class)
                .hasMessage("仅 IMPORTANT 重要公告支持强制弹窗推送")
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));
        verify(mapper, never()).updateById(any(Announcement.class));
    }

    @Test
    void saveKeepsPopupFlagsWhenRequestFieldsNull() {
        Announcement announcement = draftAnnouncement(1L);
        announcement.setForcePopup(1);
        announcement.setPopupExpiresAt(NOW.plusDays(1));
        when(mapper.selectById(1L)).thenReturn(announcement);
        when(mapper.updateById(any(Announcement.class))).thenReturn(1);
        AnnouncementServiceImpl service = newService(mock(JsonCache.class));

        // 兼容构造：forcePopup / popupExpiresAt 缺省 null → 更新保持不变
        service.update(9L, 1L, new AnnouncementSaveRequest(
                "新标题", "正文内容", Announcement.LEVEL_IMPORTANT, false));

        ArgumentCaptor<Announcement> saved = ArgumentCaptor.forClass(Announcement.class);
        verify(mapper).updateById(saved.capture());
        assertThat(saved.getValue().getForcePopup()).isEqualTo(1);
        assertThat(saved.getValue().getPopupExpiresAt()).isEqualTo(NOW.plusDays(1));
    }

    @Test
    void updateResetsForcePopupWhenLevelDemotedToNormal() {
        // level 从 IMPORTANT 降级为 NORMAL 且入参未显式传弹窗开关时 forcePopup 必须复位 0：
        // publishPopupEventIfNeeded 只看 forcePopup，残留会让 NORMAL 公告也触发全站弹窗
        Announcement announcement = draftAnnouncement(1L);
        announcement.setLevel(Announcement.LEVEL_IMPORTANT);
        announcement.setForcePopup(1);
        announcement.setPopupExpiresAt(NOW.plusDays(1));
        when(mapper.selectById(1L)).thenReturn(announcement);
        when(mapper.updateById(any(Announcement.class))).thenReturn(1);
        AnnouncementServiceImpl service = newService(mock(JsonCache.class));

        service.update(9L, 1L, new AnnouncementSaveRequest(
                "新标题", "正文内容", Announcement.LEVEL_NORMAL, false));

        ArgumentCaptor<Announcement> saved = ArgumentCaptor.forClass(Announcement.class);
        verify(mapper).updateById(saved.capture());
        assertThat(saved.getValue().getForcePopup()).isZero();
        // popupExpiresAt 维持「null → 保持原值」语义：updateById 的 NOT_NULL 策略写不了 null，force_popup=0 时该字段 inert
        assertThat(saved.getValue().getPopupExpiresAt()).isEqualTo(NOW.plusDays(1));
    }

    @Test
    void saveRejectsPopupExpiresAtNotInFuture() {
        Announcement announcement = draftAnnouncement(1L);
        announcement.setLevel(Announcement.LEVEL_IMPORTANT);
        when(mapper.selectById(1L)).thenReturn(announcement);
        AnnouncementServiceImpl service = newService(mock(JsonCache.class));

        assertThatThrownBy(() -> service.update(9L, 1L, new AnnouncementSaveRequest(
                "新标题", "正文内容", Announcement.LEVEL_IMPORTANT, false, true, NOW.minusSeconds(1))))
                .isInstanceOf(BizException.class)
                .hasMessage("弹窗截止时间需晚于当前时间")
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));
        verify(mapper, never()).updateById(any(Announcement.class));
    }

    @Test
    void saveRejectsPopupExpiresAtBeforeScheduledPublishAt() {
        Announcement announcement = draftAnnouncement(1L);
        announcement.setLevel(Announcement.LEVEL_IMPORTANT);
        announcement.setScheduledPublishAt(NOW.plusDays(2));
        when(mapper.selectById(1L)).thenReturn(announcement);
        AnnouncementServiceImpl service = newService(mock(JsonCache.class));

        assertThatThrownBy(() -> service.update(9L, 1L, new AnnouncementSaveRequest(
                "新标题", "正文内容", Announcement.LEVEL_IMPORTANT, false, true, NOW.plusDays(1))))
                .isInstanceOf(BizException.class)
                .hasMessage("弹窗截止时间不得早于定时发布时间");
        verify(mapper, never()).updateById(any(Announcement.class));
    }

    @Test
    void markReadIsIdempotentOnUniqueConflict() {
        Announcement announcement = draftAnnouncement(1L);
        announcement.setStatus(Announcement.STATUS_PUBLISHED);
        announcement.setPublishedAt(NOW.minusDays(1));
        when(mapper.selectById(1L)).thenReturn(announcement);
        when(readMapper.insert(any(AnnouncementRead.class))).thenThrow(
                new org.springframework.dao.DuplicateKeyException("uk_ann_user"));
        AnnouncementServiceImpl service = newService(mock(JsonCache.class));

        assertThatCode(() -> service.markRead(USER_A, 1L)).doesNotThrowAnyException();
        verify(readMapper).insert(any(AnnouncementRead.class));
    }

    @Test
    void markReadRejectsNonPublishedAnnouncement() {
        when(mapper.selectById(1L)).thenReturn(draftAnnouncement(1L));
        AnnouncementServiceImpl service = newService(mock(JsonCache.class));

        assertThatThrownBy(() -> service.markRead(USER_A, 1L))
                .isInstanceOf(BizException.class)
                .hasMessage("公告不存在")
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.NOT_FOUND));
        verifyNoInteractions(readMapper);
    }

    @Test
    void acknowledgeInsertsMissingReadRowThenAcknowledges() {
        Announcement announcement = draftAnnouncement(1L);
        announcement.setStatus(Announcement.STATUS_PUBLISHED);
        announcement.setPublishedAt(NOW.minusDays(1));
        when(mapper.selectById(1L)).thenReturn(announcement);
        AnnouncementServiceImpl service = newService(mock(JsonCache.class));

        service.acknowledge(USER_A, 1L);

        verify(readMapper).insert(any(AnnouncementRead.class));
        verify(readMapper).acknowledge(1L, USER_A, NOW);
    }

    @Test
    void pendingPopupsMapsEntitiesViaConverter() {
        Announcement announcement = draftAnnouncement(1L);
        announcement.setStatus(Announcement.STATUS_PUBLISHED);
        announcement.setPublishedAt(NOW.minusDays(1));
        announcement.setLevel(Announcement.LEVEL_IMPORTANT);
        announcement.setIsPinned(1);
        when(mapper.selectPendingPopups(NOW, USER_A, 5)).thenReturn(List.of(announcement));
        AnnouncementServiceImpl service = newService(mock(JsonCache.class));

        var items = service.pendingPopups(USER_A);

        assertThat(items).singleElement().satisfies(item -> {
            assertThat(item.id()).isEqualTo(1L);
            assertThat(item.title()).isEqualTo("公告");
            assertThat(item.summary()).isEqualTo("摘要");
            assertThat(item.contentMarkdown()).isEqualTo("正文");
            assertThat(item.level()).isEqualTo(Announcement.LEVEL_IMPORTANT);
            assertThat(item.pinned()).isTrue();
            assertThat(item.publishedAt()).isEqualTo(NOW.minusDays(1));
        });
    }

    @Test
    void purgeUserDataDeletesReadsForUser() {
        AnnouncementServiceImpl service = newService(mock(JsonCache.class));

        service.purgeUserData(USER_A);

        verify(readMapper).deleteByUserId(USER_A);
    }

    @Test
    void publishDueByIdWinnerAuditsAsSystemAndEmitsEventAndBumpsCache() {
        JsonCache cache = mock(JsonCache.class);
        Announcement announcement = draftAnnouncement(1L);
        announcement.setLevel(Announcement.LEVEL_IMPORTANT);
        announcement.setForcePopup(1);
        when(mapper.publishDueById(1L, NOW)).thenReturn(1);
        when(mapper.selectById(1L)).thenReturn(announcement);
        AnnouncementServiceImpl service = newService(cache);

        boolean published = service.publishDueById(1L, NOW);

        assertThat(published).isTrue();
        verify(moderationLogService).record(SystemOperator.ID, ModerationAction.ANNOUNCEMENT_AUTO_PUBLISH,
                "ANNOUNCEMENT", 1L, "公告");
        verify(eventPublisher).publishEvent(any(AnnouncementPopupEvent.class));
        verify(cache).bumpVersionAfterCommit("ann:published");
        verify(cache).bumpVersionAfterCommit("ann:latest");
    }

    @Test
    void publishDueByIdLoserDoesNothing() {
        JsonCache cache = mock(JsonCache.class);
        when(mapper.publishDueById(1L, NOW)).thenReturn(0);
        AnnouncementServiceImpl service = newService(cache);

        boolean published = service.publishDueById(1L, NOW);

        assertThat(published).isFalse();
        verifyNoInteractions(moderationLogService, eventPublisher);
        verify(cache, never()).bumpVersionAfterCommit(anyString());
    }

    private AnnouncementServiceImpl newService(JsonCache cache) {
        return new AnnouncementServiceImpl(mapper, readMapper, moderationLogService, userFacade,
                cache, eventPublisher, CLOCK);
    }

    /** 基础草稿公告：含正文 / 摘要 / 级别，未设弹窗策略 */
    private static Announcement draftAnnouncement(long id) {
        Announcement announcement = new Announcement();
        announcement.setId(id);
        announcement.setStatus(Announcement.STATUS_DRAFT);
        announcement.setCreatedBy(9L);
        announcement.setTitle("公告");
        announcement.setContentMd("正文");
        announcement.setSummary("摘要");
        announcement.setLevel(Announcement.LEVEL_NORMAL);
        announcement.setIsPinned(0);
        return announcement;
    }
}
