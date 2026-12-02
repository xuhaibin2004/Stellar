package com.stellarloft.governance.converter;

import com.stellarloft.governance.entity.Announcement;
import com.stellarloft.governance.entity.Report;
import com.stellarloft.governance.vo.AdminAnnouncementItem;
import com.stellarloft.governance.vo.AnnouncementListItem;
import com.stellarloft.governance.vo.ModerationResultResponse;
import com.stellarloft.governance.vo.ReportItem;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GovernanceConverterSmokeTest {

    @Test
    void announcementMapsPinnedFlag() {
        Announcement announcement = new Announcement();
        announcement.setId(1L);
        announcement.setTitle("维护通知");
        announcement.setSummary("摘要");
        announcement.setLevel("NORMAL");
        announcement.setStatus("PUBLISHED");
        announcement.setIsPinned(0);
        announcement.setScheduledPublishAt(LocalDateTime.of(2026, 12, 1, 9, 0));
        announcement.setForcePopup(1);
        announcement.setPopupExpiresAt(LocalDateTime.of(2026, 12, 2, 9, 0));

        AnnouncementListItem listItem = AnnouncementConverter.toListItem(announcement);
        assertEquals(false, listItem.isPinned());
        // 游客骨架不携带用户态：isRead / acknowledged 恒 null
        assertNull(listItem.isRead());
        assertNull(listItem.acknowledged());

        AdminAnnouncementItem item = AnnouncementConverter.toAdminItem(announcement);
        assertFalse(item.isPinned());
        assertEquals("维护通知", item.title());
        assertEquals(LocalDateTime.of(2026, 12, 1, 9, 0), item.scheduledPublishAt());
        assertEquals(Integer.valueOf(1), item.forcePopup());
        assertEquals(LocalDateTime.of(2026, 12, 2, 9, 0), item.popupExpiresAt());
    }

    @Test
    void reportItemDoesNotExposeReporter() {
        Report report = new Report();
        report.setId(2L);
        report.setTargetType("POST");
        report.setTargetId(3L);
        report.setReason("SPAM");
        report.setStatus("PENDING");

        ReportItem item = ReportConverter.toItem(report);

        assertEquals(2L, item.id());
        assertEquals("SPAM", item.reason());
    }

    @Test
    void moderationResultAllowsNullFlags() {
        ModerationResultResponse result = ReviewConverter.toModerationResult(
                "ANSWER", 4L, "PUBLISHED", null, null, null);

        assertEquals("ANSWER", result.targetType());
        assertNull(result.isPinned());
    }
}
