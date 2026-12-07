import type { Id } from './api';
import type { AnnouncementLevel } from './announcement';
import type { Board } from './content';

// ============================================================================
// 板块与标签治理（AdminBoardController / AdminTagController）
// ============================================================================

export interface BoardCreateRequest {
  /** URL 标识：^[a-z0-9][a-z0-9-]{1,30}$，创建后不可改 */
  slug: string;
  /** 展示名 2–20 字符 */
  name: string;
  /** 板块简介 <= 255 字符 */
  description?: string | null;
  /** 排序值 0–999（缺省 100） */
  sortOrder?: number | null;
}

export interface BoardUpdateRequest {
  name: string;
  description?: string | null;
  sortOrder?: number | null;
}

export type TagAliasSource = 'MANUAL' | 'MERGE';

export interface TagAliasItem {
  id: Id;
  alias: string;
  source: TagAliasSource | string;
  mergedFromTagId: Id | null;
  createdAt: string;
}

export interface AdminTagItem {
  id: Id;
  name: string;
  description: string | null;
  postCount: number;
  questionCount: number;
  active: boolean;
  aliases: TagAliasItem[];
  createdAt: string;
  updatedAt: string;
}

export interface AdminTagQuery {
  keyword?: string;
  active?: boolean;
  page?: number;
  pageSize?: number;
}

export interface TagCreateRequest {
  name: string;
  description?: string | null;
  aliases?: string[] | null;
}

export interface TagUpdateRequest {
  name: string;
  description?: string | null;
  keepOldNameAsAlias?: boolean | null;
}

export interface TagMergeRequest {
  sourceTagId: Id;
  targetTagId: Id;
}

// ============================================================================
// 徽章后台管理与人工颁撤（AdminBadgeController）
// ============================================================================

export interface BadgeAdminItem {
  id: Id;
  code: string;
  name: string;
  description: string;
  icon: string;
  sortOrder: number;
  isSystem: boolean;
  isActive: boolean;
  holderCount: number;
  createdAt: string | null;
  updatedAt: string | null;
}

export interface AdminBadgeSaveRequest {
  code: string;
  name: string;
  description: string;
  icon: string;
  sortOrder?: number | null;
  isActive?: boolean | null;
}

export interface AdminBadgeUpdateRequest {
  name: string;
  description: string;
  icon: string;
  sortOrder?: number | null;
  isActive?: boolean | null;
}

export interface AdminBadgeGrantRequest {
  badgeCode: string;
  reason?: string | null;
}

// ============================================================================
// 公告管理与排期统计（AdminAnnouncementController）
// ============================================================================

export type AdminAnnouncementStatus =
  | 'DRAFT'
  | 'SCHEDULED'
  | 'PUBLISHED'
  | 'ARCHIVED';

export type AdminAnnouncementStatusQuery = 'ALL' | AdminAnnouncementStatus;

export interface AdminAnnouncementAuthor {
  id: Id;
  nickname: string;
}

export interface AdminAnnouncementItem {
  id: Id;
  title: string;
  summary: string;
  level: AnnouncementLevel;
  status: AdminAnnouncementStatus;
  isPinned: boolean;
  publishedAt: string | null;
  scheduledPublishAt: string | null;
  /** 响应为数值 0/1；提交保存请求时须转为 boolean */
  forcePopup: 0 | 1;
  popupExpiresAt: string | null;
  createdAt: string;
  updatedAt: string;
  contentMarkdown: string;
  createdBy: AdminAnnouncementAuthor;
}

export interface AnnouncementSaveRequest {
  title: string;
  contentMarkdown: string;
  level: AnnouncementLevel;
  pinned: boolean;
  forcePopup?: boolean | null;
  popupExpiresAt?: string | null;
}

export interface AnnouncementScheduleRequest {
  scheduledPublishAt: string;
}

export interface AnnouncementReadStatsResponse {
  announcementId: Id;
  readCount: Id | number;
  acknowledgedCount: Id | number;
}

// ============================================================================
// 动态敏感词词库（AdminSensitiveWordController）
// ============================================================================

export type SensitiveWordCategory =
  | 'ABUSE'
  | 'PORNOGRAPHY'
  | 'ILLEGAL'
  | 'ADVERTISEMENT'
  | 'SPAM'
  | 'OTHER';

export type SensitiveWordMatchMode = 'CONTAINS' | 'WHOLE_WORD';
export type SensitiveWordSource = 'MANUAL' | 'IMPORT';

export interface SensitiveWordLexiconStatusResponse {
  dbVersion: Id | number;
  localMatcherVersion: Id | number;
  activeCount: number;
  inactiveCount: number;
  staticBaselineCount: number;
  effectiveCount: number;
  redisSyncEnabled: boolean;
  lastUpdatedAt: string | null;
}

export interface AdminSensitiveWordItem {
  id: Id;
  word: string;
  normalizedWord: string;
  category: SensitiveWordCategory | string;
  matchMode: SensitiveWordMatchMode | string;
  active: boolean;
  source: SensitiveWordSource | string;
  remark: string | null;
  createdBy: Id;
  updatedBy: Id;
  createdAt: string;
  updatedAt: string;
}

export interface SensitiveWordQuery {
  keyword?: string;
  category?: 'ALL' | SensitiveWordCategory;
  active?: boolean;
  matchMode?: 'ALL' | SensitiveWordMatchMode;
  page?: number;
  pageSize?: number;
}

export interface SensitiveWordCreateRequest {
  word: string;
  category?: SensitiveWordCategory | null;
  matchMode?: SensitiveWordMatchMode | null;
  active?: boolean | null;
  remark?: string | null;
}

export interface SensitiveWordUpdateRequest {
  word: string;
  category?: SensitiveWordCategory | null;
  matchMode?: SensitiveWordMatchMode | null;
  /** 传空串 "" 清空备注；传 null 保持原值 */
  remark?: string | null;
}

export interface SensitiveWordBatchImportRequest {
  words: string[];
  category?: SensitiveWordCategory | null;
  matchMode?: SensitiveWordMatchMode | null;
  skipDuplicates?: boolean | null;
  remark?: string | null;
}

export interface SensitiveWordBatchImportResponse {
  submitted: number;
  imported: number;
  skipped: number;
  version: Id | number;
}

export interface SensitiveWordBatchStatusRequest {
  ids: Id[];
  active: boolean;
  reason?: string | null;
}

export interface SensitiveWordBatchStatusResponse {
  requested: number;
  updated: number;
  version: Id | number;
}

export interface SensitiveWordDryRunResponse {
  hit: boolean;
  matcherWordCount: number;
  dynamicVersion: Id | number;
  matchedCategories: (SensitiveWordCategory | string)[];
}

// ============================================================================
// 治理操作日志与邮件退信抑制名单（AdminLogController / AdminSuppressionController）
// ============================================================================

export type AdminLogStatus = 'PENDING' | 'SUCCESS' | 'FAILED' | 'UNKNOWN';
export type AdminLogStatusQuery = 'ALL' | AdminLogStatus;
export type AdminLogExportFormat = 'csv' | 'jsonl';

export type ModerationLogTargetType =
  | 'POST'
  | 'COMMENT'
  | 'QUESTION'
  | 'ANSWER'
  | 'USER'
  | 'MESSAGE'
  | 'ANSWER_COMMENT'
  | 'QUESTION_COMMENT'
  | 'REPORT'
  | 'ANNOUNCEMENT'
  | 'BOARD'
  | 'TAG'
  | 'BADGE'
  | 'LOG'
  | 'SENSITIVE_WORD'
  | 'APPEAL';

export interface AdminLogOperatorSummary {
  id: Id;
  nickname: string | null;
  avatarUrl: string | null;
}

export interface AdminLogItem {
  id: Id;
  operator: AdminLogOperatorSummary;
  action: string;
  targetType: ModerationLogTargetType | string;
  targetId: Id;
  detail: string | null;
  createdAt: string;
  status: AdminLogStatus | string | null;
  error: string | null;
}

export interface AdminLogQuery {
  action?: string;
  /** 0 表示系统自动任务 */
  operatorId?: string;
  targetType?: 'ALL' | ModerationLogTargetType;
  targetId?: string;
  status?: AdminLogStatusQuery;
  from?: string;
  to?: string;
  page?: number;
  pageSize?: number;
}

export interface AdminLogExportResult {
  filename: string;
  exportCount: number | null;
  truncated: boolean;
}

export interface EmailSuppressionAdminItem {
  id: Id;
  maskedEmail: string;
  userId: Id | null;
  reason: string;
  outboxId: Id | null;
  createdAt: string;
}

export interface SuppressionReleaseResponse {
  released: boolean;
}

export type { Board };
