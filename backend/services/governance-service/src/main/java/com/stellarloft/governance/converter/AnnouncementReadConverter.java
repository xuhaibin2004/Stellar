package com.stellarloft.governance.converter;

import com.stellarloft.governance.entity.Announcement;
import com.stellarloft.governance.entity.AnnouncementRead;
import com.stellarloft.governance.service.AnnouncementDetail;
import com.stellarloft.governance.vo.AnnouncementListItem;
import com.stellarloft.governance.vo.AnnouncementPopupItem;
import com.stellarloft.governance.vo.AnnouncementReadStatsResponse;

/**
 * AnnouncementRead 的已读 / 确认态拼装转换。
 *
 * <p>公开列表缓存只存游客骨架（isRead / acknowledged 恒为 null），登录用户的状态由本类
 * 在内存重建 record——重建结果<b>绝不写回共享缓存</b>，杜绝跨用户串号。
 */
public final class AnnouncementReadConverter {

    private AnnouncementReadConverter() {
    }

    /** 列表项拼装用户已读态：已读记录缺失 → isRead=false / acknowledged=false */
    public static AnnouncementListItem withUserState(AnnouncementListItem item, AnnouncementRead read) {
        boolean isRead = read != null;
        boolean acknowledged = read != null && read.getAcknowledgedAt() != null;
        return new AnnouncementListItem(item.id(), item.title(), item.summary(), item.level(), item.isPinned(),
                item.publishedAt(), item.createdAt(), isRead, acknowledged);
    }

    /** 详情拼装用户已读态：语义同列表项 */
    public static AnnouncementDetail withUserState(AnnouncementDetail detail, AnnouncementRead read) {
        boolean isRead = read != null;
        boolean acknowledged = read != null && read.getAcknowledgedAt() != null;
        return new AnnouncementDetail(detail.id(), detail.title(), detail.summary(), detail.level(),
                detail.isPinned(), detail.publishedAt(), detail.createdAt(), detail.contentMarkdown(),
                isRead, acknowledged);
    }

    /** 待确认强制弹窗项（pinned 与公开横幅同口径） */
    public static AnnouncementPopupItem toPopupItem(Announcement announcement) {
        return new AnnouncementPopupItem(announcement.getId(), announcement.getTitle(), announcement.getSummary(),
                announcement.getContentMd(), announcement.getLevel(), isPinned(announcement),
                announcement.getPublishedAt());
    }

    /** 已读 / 确认统计 */
    public static AnnouncementReadStatsResponse toStats(Long announcementId, long readCount, long acknowledgedCount) {
        return new AnnouncementReadStatsResponse(announcementId, readCount, acknowledgedCount);
    }

    private static boolean isPinned(Announcement announcement) {
        return announcement.getIsPinned() != null && announcement.getIsPinned() == 1;
    }
}
