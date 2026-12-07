import type { Id } from './api';
import type { UserRole } from './auth';
import type { ContentStatus } from './content';
import type {
  AppealRestorationStatus,
  AppealStatus,
  AppealType,
} from './appeal';
import type { ReportReason, ReportStatus, ReportTargetType } from './report';

// ============================================================================
// 通用批量操作契约（BatchOperationResponse / BatchItemOutcome）
// ============================================================================

export type BatchItemOutcomeStatus =
  | 'RESOLVED'
  | 'CONVERGED'
  | 'CONFLICT'
  | 'FAILED';

export interface BatchItemOutcome {
  targetType: string;
  targetId: Id;
  success: boolean;
  outcome: BatchItemOutcomeStatus | string;
  errorCode: number | null;
  message: string | null;
  convergedByReportId: Id | null;
}

export interface BatchOperationResponse {
  total: number;
  succeeded: number;
  converged: number;
  failed: number;
  items: BatchItemOutcome[];
}

export interface TargetKey {
  targetType: string;
  targetId: Id;
}

// ============================================================================
// 数据统计看板（AdminStatisticsController，仅 ADMIN）
// ============================================================================

export interface OverviewResponse {
  users: number;
  posts: number;
  questions: number;
  answers: number;
  comments: number;
  pendingReports: number;
  pendingReviews: number;
  bannedUsers: number;
  mutedUsers: number;
}

export interface DailyMetricResponse {
  date: string;
  newUsers: number;
  posts: number;
  questions: number;
  answers: number;
  comments: number;
  visitors: number;
  activeUsers: number;
  votes: number;
  emailsSent: number;
}

export interface QaStatsResponse {
  total: number;
  answered: number;
  solved: number;
  answerTotal: number;
  answerRate: number;
  solvedRate: number;
  avgAnswersPerQuestion: number;
  avgFirstAnswerMinutes: number | null;
}

export interface ModerationStatsResponse {
  reportsTotal: number;
  pending: number;
  accepted: number;
  rejected: number;
  actionsLast7d: number;
  activeBans: number;
  activeMutes: number;
}

export type MailOutboxStatusKey =
  | 'pending'
  | 'sending'
  | 'sent'
  | 'failed'
  | 'skipped';

export type MailCategoryKey =
  | 'COMMENT'
  | 'MENTION'
  | 'QA'
  | 'FOLLOW'
  | 'DIGEST'
  | 'SECURITY'
  | 'TEST';

export interface MailStatsResponse {
  byStatus: Record<MailOutboxStatusKey | string, number>;
  sentLast7d: number;
  failedLast7d: number;
  skippedLast7d: number;
  successRate: number | null;
  hardBounces: number;
  suppressions: number;
  avgAttemptsSent: number | null;
  byCategory: Record<MailCategoryKey | string, number>;
}

export type ExportStatsStatusKey =
  | 'pending'
  | 'running'
  | 'completed'
  | 'failed';

export interface AccountStatsResponse {
  usersTotal: number;
  usersDeleted: number;
  pendingDeletions: number;
  exportsTotal: number;
  exportsByStatus: Record<ExportStatsStatusKey | string, number>;
  exportsLast7d: number;
  twoFactorEnabled: number;
  emailVerified: number;
  emailVerifiedRate: number | null;
}

export interface EngagementStatsResponse {
  answerVotes: number;
  questionCommentVotes: number;
  postCommentVotes: number;
  answerCommentVotes: number;
  votesTotal: number;
  votesLast7d: number;
  likes: number;
  likesLast7d: number;
  favorites: number;
  favoritesLast7d: number;
}

// ============================================================================
// 先审后发与内容治理（ReviewController / AdminContentController）
// ============================================================================

export type ReviewTargetType = 'POST' | 'QUESTION' | 'ANSWER';

export interface ReviewCounts {
  post: number;
  question: number;
  answer: number;
  total: number;
}

export interface AdminUserSummary {
  id: Id | null;
  nickname: string | null;
  avatarUrl: string | null;
}

export interface AdminTargetAuthor extends AdminUserSummary {
  role: UserRole | null;
}

export interface ReviewQueueItem {
  targetType: ReviewTargetType;
  targetId: Id;
  title: string;
  excerpt: string;
  author: AdminTargetAuthor | null;
  createdAt: string;
}

export interface ReviewResolveRequest {
  note?: string;
}

export interface BatchReviewRequest {
  decision: 'APPROVE' | 'REJECT';
  items: { targetType: ReviewTargetType; targetId: Id }[];
  note?: string;
}

export interface ModerationResultResponse {
  targetType: ReviewTargetType | string;
  targetId: Id;
  status: ContentStatus | string;
  isPinned: boolean | null;
  isFeatured: boolean | null;
  isLocked: boolean | null;
}

export type ModerationActionType =
  | 'HIDE'
  | 'UNHIDE'
  | 'LOCK'
  | 'UNLOCK'
  | 'PIN'
  | 'UNPIN'
  | 'FEATURE'
  | 'UNFEATURE'
  | 'DELETE';

export interface BatchModerationRequest {
  action: ModerationActionType;
  items: TargetKey[];
  reason?: string;
  convergePendingReports?: boolean;
}

export type AdminPostStatusQuery =
  | 'ALL'
  | 'PUBLISHED'
  | 'DRAFT'
  | 'PENDING'
  | 'REJECTED'
  | 'HIDDEN';

export type AdminQuestionStatusQuery =
  | 'ALL'
  | 'PUBLISHED'
  | 'PENDING'
  | 'REJECTED'
  | 'HIDDEN';

// ============================================================================
// 举报与申诉管理端（AdminReportController / AdminAppealController）
// ============================================================================

export type AdminReportStatusQuery = ReportStatus | 'ALL';

export type ReportTargetAction = 'NONE' | 'HIDE' | 'DELETE';

export interface AdminReportItem {
  id: Id;
  targetType: ReportTargetType | string;
  targetId: Id;
  contextId: Id | null;
  targetTitle: string | null;
  targetAuthor: AdminTargetAuthor | null;
  reporter: AdminUserSummary | null;
  reason: ReportReason | string;
  description: string | null;
  status: ReportStatus | string;
  handledBy: AdminUserSummary | null;
  handledAt: string | null;
  handleNote: string | null;
  createdAt: string;
}

export interface ResolveReportRequest {
  result: 'ACCEPTED' | 'REJECTED';
  note?: string;
  convergeSameTarget?: boolean;
  targetAction?: ReportTargetAction;
}

export interface BatchResolveReportRequest {
  reportIds: Id[];
  result: 'ACCEPTED' | 'REJECTED';
  note?: string;
  convergeSameTarget?: boolean;
}

export interface AppealCountsResponse {
  total: number;
  byType: Record<AppealType | string, number>;
}

export interface AdminAppealItem {
  id: Id;
  applicant: AdminUserSummary | null;
  appealType: AppealType | string;
  targetType: string;
  targetId: Id;
  contextId: Id | null;
  targetTitle: string | null;
  status: AppealStatus | string;
  restorationStatus: AppealRestorationStatus | string | null;
  handledBy: AdminUserSummary | null;
  handledAt: string | null;
  handleNote: string | null;
  createdAt: string;
}

export interface AdminAppealOriginLog {
  logId: Id | null;
  operatorId: Id | null;
  reason: string | null;
}

export interface AdminAppealDetailResponse extends AdminAppealItem {
  reason: string;
  evidenceUrls: string[] | null;
  originLog: AdminAppealOriginLog | null;
  ownershipVerified: boolean;
  targetGone: boolean;
}

export interface ResolveAppealRequest {
  decision: 'APPROVE' | 'REJECT';
  handleNote?: string;
}

// ============================================================================
// 用户治理、安全运维与登录审计
// ============================================================================

export type AdminUserStatus = 'ACTIVE' | 'BANNED' | 'DISABLED';

/** 后端 AdminUserController 严格校验仅允许 ALL / ACTIVE / BANNED / DISABLED */
export type AdminUserStatusQuery = 'ALL' | AdminUserStatus;

export interface AdminUserItem {
  id: Id;
  username: string;
  nickname: string;
  role: UserRole;
  status: AdminUserStatus;
  bannedUntil: string | null;
  mutedUntil: string | null;
  punishReason: string | null;
  postCount: number;
  questionCount: number;
  answerCount: number;
  createdAt: string;
}

export interface PunishRequest {
  days?: number | null;
  reason: string;
}

export interface AdminRoleUpdateRequest {
  role: UserRole;
  reason: string;
}

export interface AdminUserDisableRequest {
  reason: string;
}

export interface AdminReputationAdjustRequest {
  delta: number;
  reason: string;
}

export interface AdminReputationAdjustResponse {
  userId: Id;
  previousReputation: number;
  nominalDelta: number;
  appliedDelta: number;
  currentReputation: number;
  currentLevel: string;
}

export interface AccountSecurityAdminViewResponse {
  userId: Id;
  totpEnabled: boolean;
  totpRequired: boolean;
  totpEnabledAt: string | null;
  unusedRecoveryCodes: number;
  activeSessions: number;
  emailVerified: boolean;
  status: AdminUserStatus | string;
}

export interface AdminResetTwoFactorResponse {
  reset: boolean;
  totpRequired: boolean;
}

export interface AdminRequiredToggleRequest {
  required: boolean;
}

export interface AdminRequiredToggleResponse {
  totpRequired: boolean;
  changed: boolean;
}

export interface AdminForceLogoutResponse {
  revokedSessions: number;
}

export type AdminLoginAuditResult =
  | 'SUCCESS'
  | 'FAILED'
  | 'BLOCKED'
  | 'CHALLENGE'
  | 'RATE_LIMITED';

export interface AdminLoginAuditQuery {
  userId?: Id;
  unmatchedOnly?: boolean;
  result?: AdminLoginAuditResult | '';
  reason?: string;
  clientIp?: string;
  accountMasked?: string;
  from?: string;
  to?: string;
  page?: number;
  pageSize?: number;
}

export interface AdminLoginAuditItem {
  id: Id;
  userId: Id | null;
  accountMasked: string | null;
  result: AdminLoginAuditResult | string;
  resultLabel: string | null;
  reason: string | null;
  reasonLabel: string | null;
  ipMasked: string | null;
  deviceLabel: string | null;
  userAgent: string | null;
  createdAt: string;
}
