import type { Id } from './api';
import type { ReportTargetType } from './report';

export type AppealType =
  | 'USER_BAN'
  | 'USER_MUTE'
  | 'CONTENT_HIDE'
  | 'CONTENT_REJECT'
  | 'CONTENT_DELETE';

/** 登录态发起申诉可选类型（USER_BAN 仅走免登录入口）。 */
export type LoggedInAppealType = Exclude<AppealType, 'USER_BAN'>;

export type AppealStatus =
  | 'PENDING'
  | 'PROCESSING'
  | 'APPROVED'
  | 'REJECTED'
  | 'WITHDRAWN';

export type AppealStatusQuery = AppealStatus | 'ALL';

export type AppealRestorationStatus =
  | 'NONE'
  | 'RESTORED'
  | 'ALREADY_RESTORED'
  | 'MANUAL_REQUIRED'
  | 'FAILED';

export type AppealTargetType = Extract<
  ReportTargetType,
  | 'USER'
  | 'POST'
  | 'QUESTION'
  | 'ANSWER'
  | 'COMMENT'
  | 'ANSWER_COMMENT'
  | 'QUESTION_COMMENT'
>;

export interface AppealCreateRequest {
  appealType: LoggedInAppealType;
  targetType: AppealTargetType;
  targetId: Id;
  reason: string;
  evidenceUrls?: string[];
}

export interface BanAppealCreateRequest {
  account: string;
  password: string;
  reason: string;
  evidenceUrls?: string[];
}

export interface BanAppealStatusRequest {
  account: string;
  password: string;
}

export interface AppealCreatedResponse {
  id: Id;
  status: AppealStatus | string;
  createdAt: string;
}

export interface AppealItem {
  id: Id;
  appealType: AppealType | string;
  targetType: AppealTargetType | string;
  targetId: Id;
  contextId: Id | null;
  targetTitle: string | null;
  reason: string;
  evidenceUrls: string[] | null;
  status: AppealStatus | string;
  handleNote: string | null;
  restorationStatus: AppealRestorationStatus | string | null;
  handledAt: string | null;
  createdAt: string;
}

export interface AppealDetailResponse extends AppealItem {
  /** 原处罚 / 审核驳回原因快照 */
  originReason: string | null;
}
