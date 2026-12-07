import { del, downloadBlob, get, post } from './client';
import type { OAuthAuthorizeResponse } from '@/types/auth';
import type {
  AccountDeletionConfirmInfoResponse,
  AccountDeletionConfirmResponse,
  AccountDeletionRequest,
  AccountDeletionRequestResponse,
  AccountDeletionStatusResponse,
  AccountExportRequestResponse,
  AccountExportStatusResponse,
  AccountSecurityResponse,
  AccountSessionListResponse,
  ChangeEmailRequest,
  ChangePasswordRequest,
  ChangePasswordResponse,
  EmailConfirmInfoResponse,
  EmailConfirmResponse,
  EmailVerificationResponse,
  LoginHistoryQuery,
  LoginHistoryResponse,
  OAuthBindingItem,
  OAuthUnbindResponse,
  RecoveryCodesResponse,
  RevokeAllSessionsResponse,
  SessionRevokeResponse,
  SetPasswordRequest,
  SetPasswordResponse,
  TwoFactorDisableRequest,
  TwoFactorDisableResponse,
  TwoFactorEnableResponse,
  TwoFactorSetupResponse,
} from '@/types/account';

/** 账号安全总览 */
export function getAccountSecurity() {
  return get<AccountSecurityResponse>('/api/account/security');
}

/** 发送当前邮箱验证信 */
export function requestEmailVerification() {
  return post<EmailVerificationResponse>('/api/account/email/verification');
}

/** 发起换绑新邮箱 */
export function requestEmailChange(payload: ChangeEmailRequest) {
  return post<EmailVerificationResponse>('/api/account/email/change', payload);
}

/** 校验邮箱确认令牌（公开只读，不消费） */
export function getEmailConfirmInfo(token: string) {
  return get<EmailConfirmInfoResponse>(
    '/api/account/email/confirm',
    { token },
    { skipAuth: true },
  );
}

/** 确认邮箱验证 / 换绑（公开，消费一次性令牌） */
export function confirmEmail(token: string) {
  return post<EmailConfirmResponse>(
    '/api/account/email/confirm',
    { token },
    { skipAuth: true },
  );
}

/** 修改密码（已有密码账号，成功后全量会话失效） */
export function changePassword(payload: ChangePasswordRequest) {
  return post<ChangePasswordResponse>('/api/account/password', payload);
}

/** 首次设置本地登录密码（纯 OAuth 账号） */
export function setInitialPassword(payload: SetPasswordRequest) {
  return post<SetPasswordResponse>('/api/account/password/set', payload);
}

/** 查询已绑定第三方账号 */
export function getOAuthBindings() {
  return get<OAuthBindingItem[]>('/api/account/oauth/bindings');
}

/** 获取绑定 GitHub 授权地址 */
export function getGitHubBindAuthorizeUrl() {
  return get<OAuthAuthorizeResponse>('/api/account/oauth/github/authorize');
}

/** 完成 GitHub 绑定 */
export function bindGitHubOAuth(code: string, state: string) {
  return post<OAuthBindingItem>('/api/account/oauth/github/bind', {
    code,
    state,
  });
}

/** 解绑 GitHub */
export function unbindGitHubOAuth() {
  return del<OAuthUnbindResponse>('/api/account/oauth/github');
}

/** 生成自主 2FA 待启用种子 */
export function setupTwoFactor() {
  return post<TwoFactorSetupResponse>('/api/account/2fa/setup');
}

/** 确认启用两步验证 */
export function enableTwoFactor(code: string) {
  return post<TwoFactorEnableResponse>('/api/account/2fa/enable', { code });
}

/** 关闭两步验证 */
export function disableTwoFactor(payload: TwoFactorDisableRequest) {
  return post<TwoFactorDisableResponse>('/api/account/2fa/disable', payload);
}

/** 重新生成 10 个恢复码 */
export function regenerateRecoveryCodes(payload: TwoFactorDisableRequest) {
  return post<RecoveryCodesResponse>('/api/account/2fa/recovery-codes', payload);
}

/** 获取活跃设备会话列表 */
export function listAccountSessions() {
  return get<AccountSessionListResponse>('/api/account/sessions');
}

/** 下线指定设备会话 */
export function revokeAccountSession(id: string) {
  return del<SessionRevokeResponse>(`/api/account/sessions/${id}`);
}

/** 下线除当前设备外的全部设备会话 */
export function revokeOtherAccountSessions() {
  return del<RevokeAllSessionsResponse>('/api/account/sessions');
}

/** 查询本人登录历史 */
export function listLoginHistory(query: LoginHistoryQuery = {}) {
  return get<LoginHistoryResponse>('/api/account/login-history', {
    page: query.page ?? 1,
    pageSize: query.pageSize ?? 10,
    result: query.result || undefined,
    days: query.days,
  });
}

/** 申请个人数据导出 */
export function requestAccountExport() {
  return post<AccountExportRequestResponse>('/api/account/export');
}

/** 查询最新数据导出状态 */
export function getAccountExportStatus() {
  return get<AccountExportStatusResponse>('/api/account/export');
}

/** 下载数据导出包（携带 Bearer Token） */
export async function downloadAccountExport(exportId?: string | null) {
  const fallback = exportId
    ? `stellarloft-export-${exportId}.zip`
    : 'stellarloft-export.zip';
  const { blob, filename } = await downloadBlob('/api/account/export/download', {
    fallbackFilename: fallback,
  });
  const url = URL.createObjectURL(blob);
  const link = document.createElement('a');
  link.href = url;
  link.download = filename;
  document.body.appendChild(link);
  link.click();
  document.body.removeChild(link);
  URL.revokeObjectURL(url);
  return filename;
}

/** 发起账号注销申请 */
export function requestAccountDeletion(payload: AccountDeletionRequest) {
  return post<AccountDeletionRequestResponse>('/api/account/deletion', payload);
}

/** 补发注销确认邮件 */
export function resendAccountDeletion() {
  return post<AccountDeletionRequestResponse>('/api/account/deletion/resend');
}

/** 查询账号注销状态 */
export function getAccountDeletionStatus() {
  return get<AccountDeletionStatusResponse>('/api/account/deletion');
}

/** 撤销账号注销申请 */
export function cancelAccountDeletion() {
  return del<void>('/api/account/deletion');
}

/** 校验注销确认令牌（公开只读） */
export function getDeletionConfirmInfo(token: string) {
  return get<AccountDeletionConfirmInfoResponse>(
    '/api/account/deletion/confirm',
    { token },
    { skipAuth: true },
  );
}

/** 最终确认永久注销（公开） */
export function confirmAccountDeletion(token: string) {
  return post<AccountDeletionConfirmResponse>(
    '/api/account/deletion/confirm',
    { token },
    { skipAuth: true },
  );
}
