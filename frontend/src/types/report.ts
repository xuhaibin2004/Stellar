import type { Id } from './api';

/** 举报目标类型（与后端 common-api ReportTargetType 8 项逐字对齐）。 */
export type ReportTargetType =
  | 'POST'
  | 'COMMENT'
  | 'QUESTION'
  | 'ANSWER'
  | 'USER'
  | 'MESSAGE'
  | 'ANSWER_COMMENT'
  | 'QUESTION_COMMENT';

/** 举报原因（与后端 ReportReason 6 项逐字对齐）。 */
export type ReportReason =
  | 'SPAM'
  | 'ADVERTISEMENT'
  | 'ABUSE'
  | 'PORNOGRAPHY'
  | 'ILLEGAL'
  | 'OTHER';

export type ReportStatus = 'PENDING' | 'ACCEPTED' | 'REJECTED';

export interface ReportCreateRequest {
  targetType: ReportTargetType;
  targetId: Id;
  reason: ReportReason;
  description?: string;
}

export interface ReportCreatedResponse {
  id: Id;
  status: ReportStatus | string;
  createdAt: string;
}

export interface ReportItem {
  id: Id;
  targetType: ReportTargetType | string;
  targetId: Id;
  /** 父内容 ID：评论→帖子，回答/问题评论→问题；其余 null */
  contextId: Id | null;
  targetTitle: string | null;
  reason: ReportReason | string;
  description: string | null;
  status: ReportStatus | string;
  handleNote: string | null;
  handledAt: string | null;
  createdAt: string;
}
