import {
  del,
  downloadBlob,
  get,
  post,
  put,
  triggerBlobDownload,
} from './client';
import type { Id, PageResult } from '@/types/api';
import type { Tag } from '@/types/content';
import type {
  AdminAnnouncementItem,
  AdminBadgeGrantRequest,
  AdminBadgeSaveRequest,
  AdminBadgeUpdateRequest,
  AdminLogExportFormat,
  AdminLogExportResult,
  AdminLogItem,
  AdminLogQuery,
  AdminSensitiveWordItem,
  AdminTagItem,
  AdminTagQuery,
  AnnouncementReadStatsResponse,
  AnnouncementSaveRequest,
  AnnouncementScheduleRequest,
  BadgeAdminItem,
  Board,
  BoardCreateRequest,
  BoardUpdateRequest,
  EmailSuppressionAdminItem,
  SensitiveWordBatchImportRequest,
  SensitiveWordBatchImportResponse,
  SensitiveWordBatchStatusRequest,
  SensitiveWordBatchStatusResponse,
  SensitiveWordCreateRequest,
  SensitiveWordDryRunResponse,
  SensitiveWordLexiconStatusResponse,
  SensitiveWordQuery,
  SensitiveWordUpdateRequest,
  SuppressionReleaseResponse,
  TagCreateRequest,
  TagMergeRequest,
  TagUpdateRequest,
  TagAliasItem,
} from '@/types/adminOps';

// ============================================================================
// Batch 1: 板块管理（AdminBoardController，仅 ADMIN）
// ============================================================================

/** 后台板块全量列表（含停用，按 sortOrder / id 升序）。 */
export function listAdminBoards() {
  return get<Board[]>('/api/admin/boards');
}

export function createAdminBoard(payload: BoardCreateRequest) {
  return post<Board>('/api/admin/boards', payload);
}

export function updateAdminBoard(id: Id, payload: BoardUpdateRequest) {
  return put<Board>(`/api/admin/boards/${id}`, payload);
}

export function activateAdminBoard(id: Id) {
  return post<Board>(`/api/admin/boards/${id}/activate`);
}

export function deactivateAdminBoard(id: Id) {
  return post<Board>(`/api/admin/boards/${id}/deactivate`);
}

// ============================================================================
// Batch 1: 标签与别名/合并治理（AdminTagController，仅 ADMIN）
// ============================================================================

export function listAdminTags(params: AdminTagQuery = {}) {
  return get<PageResult<AdminTagItem>>('/api/admin/tags', {
    keyword: params.keyword?.trim() || undefined,
    active: params.active,
    page: params.page ?? 1,
    pageSize: params.pageSize ?? 10,
  });
}

export function getAdminTag(id: Id) {
  return get<AdminTagItem>(`/api/admin/tags/${id}`);
}

export function createAdminTag(payload: TagCreateRequest) {
  return post<AdminTagItem>('/api/admin/tags', payload);
}

export function updateAdminTag(id: Id, payload: TagUpdateRequest) {
  return put<AdminTagItem>(`/api/admin/tags/${id}`, payload);
}

export function activateAdminTag(id: Id) {
  return post<AdminTagItem>(`/api/admin/tags/${id}/activate`);
}

export function deactivateAdminTag(id: Id, reason?: string) {
  return post<AdminTagItem>(
    `/api/admin/tags/${id}/deactivate`,
    reason?.trim() ? { reason: reason.trim() } : {},
  );
}

export function listAdminTagAliases(id: Id) {
  return get<TagAliasItem[]>(`/api/admin/tags/${id}/aliases`);
}

export function addAdminTagAlias(id: Id, alias: string) {
  return post<TagAliasItem>(`/api/admin/tags/${id}/aliases`, { alias });
}

export function removeAdminTagAlias(id: Id, aliasId: Id) {
  return del<void>(`/api/admin/tags/${id}/aliases/${aliasId}`);
}

export function mergeAdminTags(payload: TagMergeRequest) {
  return post<Tag>('/api/admin/tags/merge', payload);
}

export function deleteAdminTag(id: Id) {
  return del<void>(`/api/admin/tags/${id}`);
}

// ============================================================================
// Batch 2: 徽章定义 CRUD 与人工颁撤（AdminBadgeController，仅 ADMIN）
// ============================================================================

export function listAdminBadges() {
  return get<BadgeAdminItem[]>('/api/admin/badges');
}

export function createAdminBadge(payload: AdminBadgeSaveRequest) {
  return post<BadgeAdminItem>('/api/admin/badges', payload);
}

export function updateAdminBadge(id: Id, payload: AdminBadgeUpdateRequest) {
  return put<BadgeAdminItem>(`/api/admin/badges/${id}`, payload);
}

export function deleteAdminBadge(id: Id) {
  return del<void>(`/api/admin/badges/${id}`);
}

/** 手动授予徽章；返回 true=新授予，false=已持有幂等跳过。 */
export function grantAdminUserBadge(
  userId: Id,
  payload: AdminBadgeGrantRequest,
) {
  return post<boolean>(`/api/admin/users/${userId}/badges`, payload);
}

/** 撤销用户已持有徽章。 */
export function revokeAdminUserBadge(
  userId: Id,
  badgeCode: string,
  reason?: string,
) {
  const trimmedReason = reason?.trim();
  return del<void>(
    `/api/admin/users/${userId}/badges/${encodeURIComponent(badgeCode)}`,
    {
      query: trimmedReason ? { reason: trimmedReason } : undefined,
    },
  );
}

// ============================================================================
// Batch 3: 公告全生命周期与已读统计（AdminAnnouncementController，仅 ADMIN）
// ============================================================================

export function listAdminAnnouncements(
  params: { status?: string; page?: number; pageSize?: number } = {},
) {
  return get<PageResult<AdminAnnouncementItem>>('/api/admin/announcements', {
    status: params.status ?? 'ALL',
    page: params.page ?? 1,
    pageSize: params.pageSize ?? 10,
  });
}

export function createAdminAnnouncement(payload: AnnouncementSaveRequest) {
  return post<AdminAnnouncementItem>('/api/admin/announcements', payload);
}

export function updateAdminAnnouncement(
  id: Id,
  payload: AnnouncementSaveRequest,
) {
  return put<AdminAnnouncementItem>(`/api/admin/announcements/${id}`, payload);
}

export function scheduleAdminAnnouncement(
  id: Id,
  payload: AnnouncementScheduleRequest,
) {
  return post<AdminAnnouncementItem>(
    `/api/admin/announcements/${id}/schedule`,
    payload,
  );
}

export function cancelScheduleAdminAnnouncement(id: Id) {
  return post<AdminAnnouncementItem>(
    `/api/admin/announcements/${id}/cancel-schedule`,
  );
}

export function getAdminAnnouncementStats(id: Id) {
  return get<AnnouncementReadStatsResponse>(
    `/api/admin/announcements/${id}/stats`,
  );
}

export function publishAdminAnnouncement(id: Id) {
  return post<AdminAnnouncementItem>(
    `/api/admin/announcements/${id}/publish`,
  );
}

export function archiveAdminAnnouncement(id: Id) {
  return post<AdminAnnouncementItem>(
    `/api/admin/announcements/${id}/archive`,
  );
}

export function deleteAdminAnnouncement(id: Id) {
  return del<void>(`/api/admin/announcements/${id}`);
}

// ============================================================================
// Batch 4: 动态敏感词词库（AdminSensitiveWordController，仅 ADMIN）
// ============================================================================

export function getSensitiveWordStatus() {
  return get<SensitiveWordLexiconStatusResponse>(
    '/api/admin/sensitive-words/status',
  );
}

export function listAdminSensitiveWords(params: SensitiveWordQuery = {}) {
  return get<PageResult<AdminSensitiveWordItem>>(
    '/api/admin/sensitive-words',
    {
      keyword: params.keyword?.trim() || undefined,
      category:
        params.category && params.category !== 'ALL'
          ? params.category
          : undefined,
      active: params.active,
      matchMode:
        params.matchMode && params.matchMode !== 'ALL'
          ? params.matchMode
          : undefined,
      page: params.page ?? 1,
      pageSize: params.pageSize ?? 10,
    },
  );
}

export function getAdminSensitiveWord(id: Id) {
  return get<AdminSensitiveWordItem>(`/api/admin/sensitive-words/${id}`);
}

export function createAdminSensitiveWord(payload: SensitiveWordCreateRequest) {
  return post<AdminSensitiveWordItem>('/api/admin/sensitive-words', payload);
}

export function updateAdminSensitiveWord(
  id: Id,
  payload: SensitiveWordUpdateRequest,
) {
  return put<AdminSensitiveWordItem>(
    `/api/admin/sensitive-words/${id}`,
    payload,
  );
}

export function activateAdminSensitiveWord(id: Id) {
  return post<AdminSensitiveWordItem>(
    `/api/admin/sensitive-words/${id}/activate`,
  );
}

export function deactivateAdminSensitiveWord(id: Id, reason?: string) {
  return post<AdminSensitiveWordItem>(
    `/api/admin/sensitive-words/${id}/deactivate`,
    reason?.trim() ? { reason: reason.trim() } : {},
  );
}

export function deleteAdminSensitiveWord(id: Id) {
  return del<void>(`/api/admin/sensitive-words/${id}`);
}

export function batchImportSensitiveWords(
  payload: SensitiveWordBatchImportRequest,
) {
  return post<SensitiveWordBatchImportResponse>(
    '/api/admin/sensitive-words/batch-import',
    payload,
  );
}

export function batchStatusSensitiveWords(
  payload: SensitiveWordBatchStatusRequest,
) {
  return post<SensitiveWordBatchStatusResponse>(
    '/api/admin/sensitive-words/batch-status',
    payload,
  );
}

export function dryRunSensitiveWords(text: string) {
  return post<SensitiveWordDryRunResponse>('/api/admin/sensitive-words/test', {
    text,
  });
}

export function reloadSensitiveWords() {
  return post<SensitiveWordLexiconStatusResponse>(
    '/api/admin/sensitive-words/reload',
  );
}

// ============================================================================
// Batch 5: 治理操作日志与邮件退信抑制名单
// ============================================================================

export function listAdminLogs(params: AdminLogQuery = {}) {
  const hasTargetType =
    Boolean(params.targetType) && params.targetType !== 'ALL';
  return get<PageResult<AdminLogItem>>('/api/admin/logs', {
    action: params.action && params.action !== 'ALL' ? params.action : undefined,
    operatorId: params.operatorId?.trim() || undefined,
    targetType: hasTargetType ? params.targetType : undefined,
    targetId:
      hasTargetType && params.targetId?.trim()
        ? params.targetId.trim()
        : undefined,
    status: params.status ?? 'ALL',
    from: params.from || undefined,
    to: params.to || undefined,
    page: params.page ?? 1,
    pageSize: params.pageSize ?? 10,
  });
}

/** 携带 Bearer Token 流式下载治理日志（CSV / JSONL）。 */
export async function exportAdminLogs(
  params: Omit<AdminLogQuery, 'page' | 'pageSize'> & {
    format: AdminLogExportFormat;
  },
): Promise<AdminLogExportResult> {
  const hasTargetType =
    Boolean(params.targetType) && params.targetType !== 'ALL';
  const fallback = `moderation-logs.${params.format}`;
  const { blob, filename, headers } = await downloadBlob(
    '/api/admin/logs/export',
    {
      fallbackFilename: fallback,
      query: {
        action:
          params.action && params.action !== 'ALL' ? params.action : undefined,
        operatorId: params.operatorId?.trim() || undefined,
        targetType: hasTargetType ? params.targetType : undefined,
        targetId:
          hasTargetType && params.targetId?.trim()
            ? params.targetId.trim()
            : undefined,
        status: params.status ?? 'ALL',
        from: params.from || undefined,
        to: params.to || undefined,
        format: params.format,
      },
    },
  );
  triggerBlobDownload(blob, filename);

  const countHeader = headers.get('X-Export-Count');
  const exportCount =
    countHeader !== null && /^\d+$/.test(countHeader)
      ? Number(countHeader)
      : null;
  const truncated = headers.get('X-Export-Truncated') === 'true';

  return { filename, exportCount, truncated };
}

export function listAdminSuppressions(
  params: { page?: number; pageSize?: number } = {},
) {
  return get<PageResult<EmailSuppressionAdminItem>>('/api/admin/suppressions', {
    page: params.page ?? 1,
    pageSize: params.pageSize ?? 20,
  });
}

export function releaseAdminSuppression(id: Id) {
  return del<SuppressionReleaseResponse>(`/api/admin/suppressions/${id}`);
}
