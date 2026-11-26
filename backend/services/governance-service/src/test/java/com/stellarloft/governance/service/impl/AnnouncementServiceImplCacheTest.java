package com.stellarloft.governance.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.common.cache.InMemoryCacheStore;
import com.stellarloft.common.cache.JsonCache;
import com.stellarloft.governance.client.UserFacade;
import com.stellarloft.governance.dto.AnnouncementSaveRequest;
import com.stellarloft.governance.entity.Announcement;
import com.stellarloft.governance.map.AnnouncementMapper;
import com.stellarloft.governance.service.ModerationLogService;
import com.stellarloft.governance.vo.AnnouncementListItem;
import com.stellarloft.moderation.api.ModerationAction;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AnnouncementServiceImplCacheTest {

    @Test
    void pagePublishedServesCachedPageWithoutQuery() {
        AnnouncementMapper mapper = mock(AnnouncementMapper.class);
        JsonCache cache = new JsonCache(new ObjectMapper(), new InMemoryCacheStore());
        PageResult<AnnouncementListItem> cached = new PageResult<>(List.of(), 0, 1, 10);
        cache.put(cache.versionedKey("ann:published", "1:10"), cached, Duration.ofMinutes(5));
        AnnouncementServiceImpl service = new AnnouncementServiceImpl(
                mapper, mock(ModerationLogService.class), mock(UserFacade.class), cache);

        PageResult<AnnouncementListItem> result = service.pagePublished(1, 10);

        assertThat(result).isEqualTo(cached);
        verifyNoInteractions(mapper);
    }

    @Test
    void publishInvalidatesPublishedAndLatestCachesAfterCommit() {
        AnnouncementMapper mapper = mock(AnnouncementMapper.class);
        JsonCache cache = mock(JsonCache.class);
        Announcement announcement = new Announcement();
        announcement.setId(1L);
        announcement.setStatus(Announcement.STATUS_DRAFT);
        announcement.setCreatedBy(9L);
        announcement.setTitle("公告");
        announcement.setIsPinned(0);
        when(mapper.selectById(1L)).thenReturn(announcement);
        when(mapper.updateById(any(Announcement.class))).thenReturn(1);
        AnnouncementServiceImpl service = new AnnouncementServiceImpl(
                mapper, mock(ModerationLogService.class), mock(UserFacade.class), cache);

        service.publish(2L, 1L);

        verify(cache).bumpVersionAfterCommit("ann:published");
        verify(cache).bumpVersionAfterCommit("ann:latest");
    }

    @Test
    void publishAuditsActualOperatorInsteadOfCreator() {
        AnnouncementMapper mapper = mock(AnnouncementMapper.class);
        JsonCache cache = mock(JsonCache.class);
        ModerationLogService moderationLogService = mock(ModerationLogService.class);
        Announcement announcement = new Announcement();
        announcement.setId(1L);
        announcement.setStatus(Announcement.STATUS_DRAFT);
        announcement.setCreatedBy(9L);
        announcement.setTitle("公告");
        announcement.setIsPinned(0);
        when(mapper.selectById(1L)).thenReturn(announcement);
        when(mapper.updateById(any(Announcement.class))).thenReturn(1);
        AnnouncementServiceImpl service = new AnnouncementServiceImpl(
                mapper, moderationLogService, mock(UserFacade.class), cache);

        service.publish(2L, 1L);

        verify(moderationLogService).record(2L, ModerationAction.ANNOUNCEMENT_PUBLISH,
                "ANNOUNCEMENT", 1L, "公告");
    }

    @Test
    void repeatedPublishDoesNotBumpAgain() {
        AnnouncementMapper mapper = mock(AnnouncementMapper.class);
        JsonCache cache = mock(JsonCache.class);
        Announcement announcement = new Announcement();
        announcement.setId(1L);
        announcement.setStatus(Announcement.STATUS_PUBLISHED);
        announcement.setCreatedBy(9L);
        announcement.setTitle("公告");
        announcement.setIsPinned(0);
        when(mapper.selectById(1L)).thenReturn(announcement);
        AnnouncementServiceImpl service = new AnnouncementServiceImpl(
                mapper, mock(ModerationLogService.class), mock(UserFacade.class), cache);

        service.publish(2L, 1L);

        verify(cache, never()).bumpVersionAfterCommit(anyString());
    }

    @Test
    void updateInvalidatesPublishedAndLatestCachesAfterCommit() {
        AnnouncementMapper mapper = mock(AnnouncementMapper.class);
        JsonCache cache = mock(JsonCache.class);
        Announcement announcement = new Announcement();
        announcement.setId(1L);
        announcement.setStatus(Announcement.STATUS_PUBLISHED);
        announcement.setCreatedBy(9L);
        announcement.setTitle("公告");
        announcement.setIsPinned(0);
        when(mapper.selectById(1L)).thenReturn(announcement);
        when(mapper.updateById(any(Announcement.class))).thenReturn(1);
        AnnouncementServiceImpl service = new AnnouncementServiceImpl(
                mapper, mock(ModerationLogService.class), mock(UserFacade.class), cache);

        service.update(9L, 1L, new AnnouncementSaveRequest(
                "新标题", "正文内容", Announcement.LEVEL_NORMAL, false));

        verify(cache).bumpVersionAfterCommit("ann:published");
        verify(cache).bumpVersionAfterCommit("ann:latest");
    }

    @Test
    void archiveInvalidatesPublishedAndLatestCachesAfterCommit() {
        AnnouncementMapper mapper = mock(AnnouncementMapper.class);
        JsonCache cache = mock(JsonCache.class);
        Announcement announcement = new Announcement();
        announcement.setId(1L);
        announcement.setStatus(Announcement.STATUS_PUBLISHED);
        announcement.setCreatedBy(9L);
        announcement.setTitle("公告");
        announcement.setIsPinned(0);
        when(mapper.selectById(1L)).thenReturn(announcement);
        when(mapper.updateById(any(Announcement.class))).thenReturn(1);
        AnnouncementServiceImpl service = new AnnouncementServiceImpl(
                mapper, mock(ModerationLogService.class), mock(UserFacade.class), cache);

        service.archive(2L, 1L);

        verify(cache).bumpVersionAfterCommit("ann:published");
        verify(cache).bumpVersionAfterCommit("ann:latest");
    }

    @Test
    void deleteInvalidatesPublishedAndLatestCachesAfterCommit() {
        AnnouncementMapper mapper = mock(AnnouncementMapper.class);
        JsonCache cache = mock(JsonCache.class);
        Announcement announcement = new Announcement();
        announcement.setId(1L);
        announcement.setStatus(Announcement.STATUS_ARCHIVED);
        announcement.setCreatedBy(9L);
        announcement.setTitle("公告");
        announcement.setIsPinned(0);
        when(mapper.selectById(1L)).thenReturn(announcement);
        when(mapper.deleteById(1L)).thenReturn(1);
        AnnouncementServiceImpl service = new AnnouncementServiceImpl(
                mapper, mock(ModerationLogService.class), mock(UserFacade.class), cache);

        service.delete(2L, 1L);

        verify(cache).bumpVersionAfterCommit("ann:published");
        verify(cache).bumpVersionAfterCommit("ann:latest");
    }
}
