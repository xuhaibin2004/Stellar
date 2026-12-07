import type { Id } from './api';
import type { TwoFactorEnrollSetup } from './auth';

/** 第三方 OAuth 绑定项（identity-service OAuthBindingItem）。 */
export interface OAuthBindingItem {
  provider: string;
  providerUsername: string | null;
  providerAvatarUrl: string | null;
  boundAt: string;
}

export interface OAuthUnbindResponse {
  provider: string;
  unbound: boolean;
}

/** 账号安全总览（GET /api/account/security）。 */
export interface AccountSecurityResponse {
  email: string | null;
  emailVerified: boolean;
  emailVerifiedAt: string | null;
  pendingEmail: string | null;
  pendingEmailExpiresAt: string | null;
  twoFactorEnabled: boolean;
  twoFactorEnabledAt: string | null;
  twoFactorPending: boolean;
  recoveryCodesRemaining: number;
  hasPassword: boolean;
  oauthBindings: OAuthBindingItem[];
}

export interface EmailVerificationResponse {
  queued: boolean;
  expiresAt: string;
}

export interface ChangeEmailRequest {
  newEmail: string;
  password: string;
}

export interface EmailConfirmInfoResponse {
  valid: boolean;
  reason: 'NOT_FOUND' | 'USED' | 'EXPIRED' | 'INVALID' | string | null;
  purpose: 'VERIFY_EMAIL' | 'CHANGE_EMAIL' | string | null;
  email: string | null;
  expiresAt: string | null;
}

export interface EmailConfirmResponse {
  purpose: 'VERIFY_EMAIL' | 'CHANGE_EMAIL' | string;
  email: string;
  changed: boolean;
}

export interface ChangePasswordRequest {
  currentPassword: string;
  newPassword: string;
}

export interface ChangePasswordResponse {
  changed: boolean;
  reloginRequired: boolean;
}

export interface SetPasswordRequest {
  newPassword: string;
}

export interface SetPasswordResponse {
  hasPassword: boolean;
}

/** 自主启用 2FA 待启用种子（与 TwoFactorEnrollSetup 结构逐字段一致）。 */
export type TwoFactorSetupResponse = TwoFactorEnrollSetup;

export interface TwoFactorEnableResponse {
  enabled: boolean;
  enabledAt: string;
  recoveryCodes: string[];
  recoveryCodesRemaining: number;
}

export interface TwoFactorDisableRequest {
  password: string;
  code: string;
}

export interface TwoFactorDisableResponse {
  enabled: boolean;
}

export interface RecoveryCodesResponse {
  recoveryCodes: string[];
  recoveryCodesRemaining: number;
}

/** 在线设备 / 会话项（AccountSessionItem）。 */
export interface AccountSessionItem {
  id: Id;
  deviceLabel: string;
  userAgent: string | null;
  ipMasked: string | null;
  createdAt: string;
  lastUsedAt: string | null;
  expiresAt: string;
  current: boolean;
}

export interface AccountSessionListResponse {
  items: AccountSessionItem[];
  total: number;
}

export interface SessionRevokeResponse {
  revoked: boolean;
  currentRevoked: boolean;
}

export interface RevokeAllSessionsResponse {
  revokedCount: number;
}

export type LoginHistoryResult =
  | 'SUCCESS'
  | 'FAILED'
  | 'BLOCKED'
  | 'CHALLENGE'
  | 'RATE_LIMITED';

export interface LoginHistoryItem {
  id: Id;
  result: LoginHistoryResult | string;
  resultLabel: string;
  reason: string | null;
  reasonLabel: string | null;
  accountMasked: string | null;
  deviceLabel: string;
  userAgent: string | null;
  ipMasked: string | null;
  createdAt: string;
}

export interface LoginHistoryResponse {
  list: LoginHistoryItem[];
  total: number;
  page: number;
  pageSize: number;
  retentionDays: number;
}

export interface LoginHistoryQuery {
  page?: number;
  pageSize?: number;
  result?: LoginHistoryResult | '';
  days?: number;
}

/** 数据导出状态字面量（与 backend common-api ExportStatus 对齐）。 */
export type ExportStatus = 'PENDING' | 'RUNNING' | 'COMPLETED' | 'FAILED';

export interface AccountExportRequestResponse {
  exportId: Id;
  status: ExportStatus | string;
}

export interface AccountExportStatusResponse {
  exportId: Id | null;
  status: ExportStatus | string | null;
  /** 后端 Long 经 Jackson 序列化为字符串，格式化前须 Number(fileSize) */
  fileSize: string | null;
  error: string | null;
  createdAt: string | null;
  completedAt: string | null;
  downloadable: boolean;
}

export interface AccountDeletionRequest {
  password: string;
  totpCode?: string;
}

export interface AccountDeletionRequestResponse {
  emailSent: boolean;
  emailMasked: string | null;
  expiresAt: string;
  mailStatus: 'QUEUED' | 'SUPPRESSED' | 'FAILED' | 'ALREADY_REQUESTED' | string;
  reason: string | null;
  canResend: boolean;
}

export interface AccountDeletionStatusResponse {
  pending: boolean;
  requestedAt: string | null;
  expiresAt: string | null;
}

export interface AccountDeletionConfirmInfoResponse {
  valid: boolean;
  reason: 'NOT_FOUND' | 'USED' | 'EXPIRED' | 'INVALID' | string | null;
  nicknameMasked: string | null;
  expiresAt: string | null;
  used: boolean;
}

export interface AccountDeletionConfirmResponse {
  deleted: boolean;
  reason: 'USED' | 'EXPIRED' | 'INVALID' | string | null;
  emailMasked: string | null;
}
