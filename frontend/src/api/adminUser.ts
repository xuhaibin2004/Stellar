import { get, post, put } from './client';
import type { Id, PageResult } from '@/types/api';
import type {
  AccountSecurityAdminViewResponse,
  AdminForceLogoutResponse,
  AdminLoginAuditItem,
  AdminLoginAuditQuery,
  AdminReputationAdjustRequest,
  AdminReputationAdjustResponse,
  AdminRequiredToggleResponse,
  AdminResetTwoFactorResponse,
  AdminRoleUpdateRequest,
  AdminUserDisableRequest,
  AdminUserItem,
  AdminUserStatusQuery,
  PunishRequest,
} from '@/types/admin';

/** 后台用户列表（MODERATOR + ADMIN） */
export function listAdminUsers(
  params: {
    keyword?: string;
    status?: AdminUserStatusQuery;
    page?: number;
    pageSize?: number;
  } = {},
) {
  return get<PageResult<AdminUserItem>>('/api/admin/users', {
    keyword: params.keyword?.trim() || undefined,
    status: params.status ?? 'ALL',
    page: params.page ?? 1,
    pageSize: params.pageSize ?? 10,
  });
}

export function banAdminUser(id: Id, payload: PunishRequest) {
  return post<AdminUserItem>(`/api/admin/users/${id}/ban`, payload);
}

export function unbanAdminUser(id: Id) {
  return post<AdminUserItem>(`/api/admin/users/${id}/unban`);
}

export function muteAdminUser(id: Id, payload: PunishRequest) {
  return post<AdminUserItem>(`/api/admin/users/${id}/mute`, payload);
}

export function unmuteAdminUser(id: Id) {
  return post<AdminUserItem>(`/api/admin/users/${id}/unmute`);
}

/** 修改用户角色（仅 ADMIN；变更后服务端强制下线该用户） */
export function changeAdminUserRole(id: Id, payload: AdminRoleUpdateRequest) {
  return put<AdminUserItem>(`/api/admin/users/${id}/role`, payload);
}

/** 停用账号（仅 ADMIN） */
export function disableAdminUser(id: Id, payload: AdminUserDisableRequest) {
  return post<AdminUserItem>(`/api/admin/users/${id}/disable`, payload);
}

/** 启用账号（仅 ADMIN） */
export function enableAdminUser(id: Id) {
  return post<AdminUserItem>(`/api/admin/users/${id}/enable`);
}

/** 人工调分（仅 ADMIN） */
export function adjustAdminUserReputation(
  id: Id,
  payload: AdminReputationAdjustRequest,
) {
  return post<AdminReputationAdjustResponse>(
    `/api/admin/users/${id}/reputation`,
    payload,
  );
}

// ===== ADMIN 专属账号安全运维 =====

export function getAdminUserSecurity(userId: Id) {
  return get<AccountSecurityAdminViewResponse>(
    `/api/admin/users/${userId}/security`,
  );
}

export function resetAdminUserTwoFactor(userId: Id) {
  return post<AdminResetTwoFactorResponse>(
    `/api/admin/users/${userId}/security/2fa/reset`,
  );
}

export function setAdminUserTwoFactorRequired(userId: Id, required: boolean) {
  return put<AdminRequiredToggleResponse>(
    `/api/admin/users/${userId}/security/2fa/required`,
    { required },
  );
}

export function forceLogoutAdminUser(userId: Id) {
  return post<AdminForceLogoutResponse>(
    `/api/admin/users/${userId}/security/force-logout`,
  );
}

// ===== 全站登录审计（仅 ADMIN） =====

export function listAdminLoginAudits(params: AdminLoginAuditQuery = {}) {
  return get<PageResult<AdminLoginAuditItem>>('/api/admin/login-audits', {
    userId: params.userId?.trim() || undefined,
    unmatchedOnly: params.unmatchedOnly ?? false,
    result: params.result || undefined,
    reason: params.reason?.trim() || undefined,
    clientIp: params.clientIp?.trim() || undefined,
    accountMasked: params.accountMasked?.trim() || undefined,
    from: params.from || undefined,
    to: params.to || undefined,
    page: params.page ?? 1,
    pageSize: params.pageSize ?? 10,
  });
}
