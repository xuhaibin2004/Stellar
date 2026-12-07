import { get, post, put } from './client';
import type { Id, PageResult } from '@/types/api';
import type {
  GenerateDigestResponse,
  NotificationDigestDetailResponse,
  NotificationDigestSettingResponse,
  NotificationDigestSummaryResponse,
  NotificationListResponse,
  NotificationPreferenceResponse,
  ReadResultResponse,
  UnreadCountResponse,
  UpdateNotificationDigestSettingRequest,
  UpdateNotificationPreferenceRequest,
} from '@/types/notification';

/** 站内通知分页列表。 */
export function listNotifications({
  page = 1,
  pageSize = 10,
  unreadOnly = false,
}: {
  page?: number;
  pageSize?: number;
  unreadOnly?: boolean;
} = {}) {
  return get<NotificationListResponse>('/api/notifications', {
    page,
    pageSize,
    unreadOnly,
  });
}

/** 获取站内通知未读数（SSE 建连前兜底）。 */
export function getNotificationUnreadCount() {
  return get<UnreadCountResponse>('/api/notifications/unread-count');
}

/** 标记单条通知已读。 */
export function markNotificationRead(id: Id) {
  return post<ReadResultResponse>(`/api/notifications/${id}/read`);
}

/** 全部通知标为已读。 */
export function markAllNotificationsRead() {
  return post<ReadResultResponse>('/api/notifications/read-all');
}

/** 获取通知偏好设置（无行时返回 6 项全 true）。 */
export function getNotificationPreferences() {
  return get<NotificationPreferenceResponse>('/api/notifications/preferences');
}

/** 更新通知偏好设置（6 项全量提交）。 */
export function updateNotificationPreferences(
  payload: UpdateNotificationPreferenceRequest,
) {
  return put<NotificationPreferenceResponse>(
    '/api/notifications/preferences',
    payload,
  );
}

/** 获取通知摘要推送设置。 */
export function getDigestSettings() {
  return get<NotificationDigestSettingResponse>(
    '/api/notifications/digest-settings',
  );
}

/** 更新通知摘要推送设置（4 字段全量提交）。 */
export function updateDigestSettings(
  payload: UpdateNotificationDigestSettingRequest,
) {
  return put<NotificationDigestSettingResponse>(
    '/api/notifications/digest-settings',
    payload,
  );
}

/** 历史通知摘要分页列表。 */
export function listDigests(page = 1, pageSize = 10) {
  return get<PageResult<NotificationDigestSummaryResponse>>(
    '/api/notifications/digests',
    { page, pageSize },
  );
}

/** 通知摘要详情（含分组快照）。 */
export function getDigestDetail(id: Id) {
  return get<NotificationDigestDetailResponse>(
    `/api/notifications/digests/${id}`,
  );
}

/** 立即生成通知摘要。 */
export function generateDigestNow() {
  return post<GenerateDigestResponse>('/api/notifications/digests/generate');
}
