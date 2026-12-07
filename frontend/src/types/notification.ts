import type { Id } from './api';

export type NotificationType =
  | 'COMMENT_POST'
  | 'REPLY_COMMENT'
  | 'LIKE_POST'
  | 'FAVORITE_POST'
  | 'ANSWER_QUESTION'
  | 'ACCEPT_ANSWER'
  | 'FOLLOW_USER'
  | 'VOTE_ANSWER'
  | 'VOTE_ANSWER_COMMENT'
  | 'VOTE_QUESTION_COMMENT'
  | 'VOTE_POST_COMMENT'
  | 'ANSWER_COMMENT'
  | 'REPLY_ANSWER_COMMENT'
  | 'COMMENT_QUESTION'
  | 'REPLY_QUESTION_COMMENT'
  | 'REPORT_RESULT'
  | 'CONTENT_MODERATED'
  | 'ACCOUNT_PUNISHED'
  | 'ACCOUNT_UNBANNED'
  | 'ACCOUNT_UNMUTED'
  | 'CONTENT_REVIEWED'
  | 'BADGE_EARNED'
  | 'MENTION'
  | 'DIGEST'
  | 'SYSTEM'
  | 'APPEAL_RESOLVED'
  | (string & {});

export interface NotificationActor {
  id: Id;
  nickname: string;
  avatarUrl: string | null;
}

export interface NotificationResponse {
  id: Id;
  type: NotificationType;
  content: string;
  actor: NotificationActor | null;
  postId: Id | null;
  commentId: Id | null;
  questionId: Id | null;
  answerId: Id | null;
  answerCommentId: Id | null;
  questionCommentId: Id | null;
  digestId: Id | null;
  isRead: boolean;
  createdAt: string;
}

export interface NotificationListResponse {
  list: NotificationResponse[];
  total: number;
  page: number;
  pageSize: number;
  unreadCount: number;
}

export interface UnreadCountResponse {
  count: number;
}

export interface ReadResultResponse {
  unreadCount: number;
}

export interface NotificationPreferenceResponse {
  mentionEnabled: boolean;
  commentEnabled: boolean;
  interactionEnabled: boolean;
  followEnabled: boolean;
  qaEnabled: boolean;
  badgeEnabled: boolean;
}

export type UpdateNotificationPreferenceRequest = NotificationPreferenceResponse;

export type DigestFrequency = 'DAILY' | 'WEEKLY';

export interface NotificationDigestSettingResponse {
  enabled: boolean;
  frequency: DigestFrequency;
  deliveryHour: number;
  deliveryDayOfWeek: number;
  lastGeneratedAt: string | null;
}

export interface UpdateNotificationDigestSettingRequest {
  enabled: boolean;
  frequency: DigestFrequency;
  deliveryHour: number;
  deliveryDayOfWeek: number;
}

export interface NotificationDigestSummaryResponse {
  id: Id;
  frequency: DigestFrequency;
  periodStart: string;
  periodEnd: string;
  notificationCount: number;
  actorCount: number;
  groupCount: number;
  createdAt: string;
}

export interface NotificationDigestItemResponse {
  groupKey: string;
  label: string;
  count: number;
  sampleContent: string;
  actorId: Id | null;
  postId: Id | null;
  commentId: Id | null;
  questionId: Id | null;
  answerId: Id | null;
  answerCommentId: Id | null;
  questionCommentId: Id | null;
  latestAt: string;
  targetPath: string | null;
}

export interface NotificationDigestDetailResponse {
  id: Id;
  frequency: DigestFrequency;
  periodStart: string;
  periodEnd: string;
  notificationCount: number;
  actorCount: number;
  groupCount: number;
  createdAt: string;
  items: NotificationDigestItemResponse[];
}

export interface GenerateDigestResponse {
  created: boolean;
  digest: NotificationDigestDetailResponse | null;
}
