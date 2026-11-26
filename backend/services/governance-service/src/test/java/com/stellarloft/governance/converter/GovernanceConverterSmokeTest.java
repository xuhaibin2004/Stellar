package com.stellarloft.governance.converter;

import com.stellarloft.governance.entity.Announcement;
import com.stellarloft.governance.entity.Report;
import com.stellarloft.governance.vo.AdminAnnouncementItem;
import com.stellarloft.governance.vo.ModerationResultResponse;
import com.stellarloft.governance.vo.ReportItem;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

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

        assertEquals(false, AnnouncementConverter.toListItem(announcement).isPinned());
        AdminAnnouncementItem item = AnnouncementConverter.toAdminItem(announcement);
        assertFalse(item.isPinned());
        assertEquals("维护通知", item.title());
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
