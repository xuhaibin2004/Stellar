import { get, post } from './client';
import type { Id, PageResult } from '@/types/api';
import type {
  AnnouncementDetail,
  AnnouncementListItem,
  AnnouncementPopupItem,
} from '@/types/announcement';

/** 首页顶部公告条（limit 1-5，默认 3）。 */
export function listLatestAnnouncements(limit = 3) {
  return get<AnnouncementListItem[]>('/api/announcements/latest', { limit });
}

/** 公告列表。 */
export function listAnnouncements(page = 1, pageSize = 10) {
  return get<PageResult<AnnouncementListItem>>('/api/announcements', {
    page,
    pageSize,
  });
}

/** 公告详情。 */
export function getAnnouncement(id: Id) {
  return get<AnnouncementDetail>(`/api/announcements/${id}`);
}

/** 待确认强制弹窗（需登录）。 */
export function listPendingPopups() {
  return get<AnnouncementPopupItem[]>('/api/announcements/pending-popups');
}

/** 标记已读（需登录，幂等）。 */
export function markAnnouncementRead(id: Id) {
  return post<void>(`/api/announcements/${id}/read`);
}

/** 确认强制弹窗（需登录，幂等）。 */
export function acknowledgeAnnouncement(id: Id) {
  return post<void>(`/api/announcements/${id}/acknowledge`);
}
