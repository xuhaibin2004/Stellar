package com.stellarloft.governance.converter;

import com.stellarloft.governance.entity.Announcement;
import com.stellarloft.governance.service.AnnouncementDetail;
import com.stellarloft.governance.vo.AdminAnnouncementItem;
import com.stellarloft.governance.vo.AnnouncementListItem;
import com.stellarloft.identity.api.UserBrief;

/** Announcement 的 Entity ↔ VO 转换。 */
public final class AnnouncementConverter {

    private AnnouncementConverter() {
    }

    /**
     * 公开列表项（游客骨架）：isRead / acknowledged 恒为 null，登录用户的状态
     * 由 {@link AnnouncementReadConverter#withUserState} 在内存拼装。
     */
    public static AnnouncementListItem toListItem(Announcement announcement) {
        return new AnnouncementListItem(announcement.getId(), announcement.getTitle(), announcement.getSummary(),
                announcement.getLevel(), isPinned(announcement), announcement.getPublishedAt(),
                announcement.getCreatedAt(), null, null);
    }

    /** 公开详情（游客骨架）：isRead / acknowledged 恒为 null，拼装语义同上 */
    public static AnnouncementDetail toDetail(Announcement announcement) {
        return new AnnouncementDetail(announcement.getId(), announcement.getTitle(), announcement.getSummary(),
                announcement.getLevel(), isPinned(announcement), announcement.getPublishedAt(),
                announcement.getCreatedAt(), announcement.getContentMd(), null, null);
    }

    public static AdminAnnouncementItem toAdminItem(Announcement announcement, UserBrief author) {
        AdminAnnouncementItem.Author authorSummary = author == null
                ? new AdminAnnouncementItem.Author(announcement.getCreatedBy(), null)
                : new AdminAnnouncementItem.Author(author.id(), nicknameOf(author));
        return new AdminAnnouncementItem(announcement.getId(), announcement.getTitle(), announcement.getSummary(),
                announcement.getLevel(), announcement.getStatus(), isPinned(announcement),
                announcement.getPublishedAt(), announcement.getScheduledPublishAt(), announcement.getForcePopup(),
                announcement.getPopupExpiresAt(), announcement.getCreatedAt(), announcement.getUpdatedAt(),
                announcement.getContentMd(), authorSummary);
    }

    public static AdminAnnouncementItem toAdminItem(Announcement announcement) {
        return toAdminItem(announcement, null);
    }

    private static boolean isPinned(Announcement announcement) {
        return announcement.getIsPinned() != null && announcement.getIsPinned() == 1;
    }

    private static String nicknameOf(UserBrief author) {
        return author.nickname() == null || author.nickname().isBlank() ? author.username() : author.nickname();
    }
}
