import type { Id } from './api';

/**
 * 公告级别。
 * 注意：后端实际枚举为 NORMAL / IMPORTANT（不是 INFO / WARNING / URGENT）。
 */
export type AnnouncementLevel = 'NORMAL' | 'IMPORTANT';

/** 公开公告列表项 / 横幅项（AnnouncementListItem）。 */
export interface AnnouncementListItem {
  id: Id;
  title: string;
  summary: string;
  level: AnnouncementLevel;
  isPinned: boolean;
  publishedAt: string;
  createdAt: string;
  /** 当前用户是否已读；游客固定 null */
  isRead: boolean | null;
  /** 当前用户是否已确认强制弹窗；游客固定 null */
  acknowledged: boolean | null;
}

/** 公告详情（AnnouncementDetail）：列表项全部字段 + Markdown 正文。 */
export interface AnnouncementDetail extends AnnouncementListItem {
  contentMarkdown: string;
}

/** 待确认强制弹窗项（AnnouncementPopupItem）。 */
export interface AnnouncementPopupItem {
  id: Id;
  title: string;
  summary: string;
  contentMarkdown: string;
  level: AnnouncementLevel;
  /** 是否置顶横幅 */
  pinned: boolean;
  publishedAt: string;
}
