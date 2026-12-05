import { get, post } from './client';
import type {
  LoginRequest,
  LoginResponse,
  OAuthAuthorizeResponse,
  OAuthProvider,
  RegisterEmailCodeResponse,
  RegisterRequest,
  RegisterResponse,
  ResetPasswordResponse,
  ResetTokenValidation,
  TwoFactorEnrollEnableResponse,
  TwoFactorEnrollSetup,
} from '@/types/auth';

/** 发送注册邮箱验证码。 */
export function sendRegisterEmailCode(email: string) {
  return post<RegisterEmailCodeResponse>('/api/auth/register/email-code', {
    email,
  });
}

/** 邮箱验证码注册（不自动登录）。 */
export function register(payload: RegisterRequest) {
  return post<RegisterResponse>('/api/auth/register', payload);
}

/** 账号密码登录（可能返回 2FA 挑战）。 */
export function login(payload: LoginRequest) {
  return post<LoginResponse>('/api/auth/login', payload);
}

/** 刷新令牌（正常流程由 client 自动处理，此处供显式调用）。 */
export function refresh(refreshToken: string) {
  return post<LoginResponse>('/api/auth/refresh', { refreshToken });
}

/** 登出：返回 204 No Content。 */
export function logout(refreshToken: string) {
  return post<void>('/api/auth/logout', { refreshToken });
}

/** 两步验证登录（支持 6 位 TOTP 或 XXXX-XXXX-XXXX-XXXX 恢复码）。 */
export function verifyTwoFactor(challengeToken: string, code: string) {
  return post<LoginResponse>('/api/auth/2fa/verify', { challengeToken, code });
}

/** 强制 2FA 注册：生成密钥。 */
export function setupTwoFactorEnroll(challengeToken: string) {
  return post<TwoFactorEnrollSetup>('/api/auth/2fa/enroll/setup', {
    challengeToken,
  });
}

/** 强制 2FA 注册：验证并完成登录，返回一次性恢复码。 */
export function enableTwoFactorEnroll(challengeToken: string, code: string) {
  return post<TwoFactorEnrollEnableResponse>('/api/auth/2fa/enroll/enable', {
    challengeToken,
    code,
  });
}

/** 查询已启用 OAuth 平台。 */
export function getOAuthProviders() {
  return get<OAuthProvider[]>('/api/auth/oauth/providers');
}

/** 获取 GitHub 授权链接。 */
export function getGitHubAuthorizeUrl() {
  return get<OAuthAuthorizeResponse>('/api/auth/oauth/github/authorize');
}

/** GitHub OAuth 回调登录（同样可能返回 2FA 挑战）。 */
export function githubCallback(code: string, state: string) {
  return post<LoginResponse>('/api/auth/oauth/github/callback', {
    code,
    state,
  });
}

/** 发送找回密码邮件（防枚举恒返回 accepted: true）。 */
export function forgotPassword(email: string) {
  return post<{ accepted: boolean }>('/api/account/password/forgot', {
    email,
  });
}

/** 校验重置密码令牌。 */
export function validateResetToken(token: string) {
  return get<ResetTokenValidation>('/api/account/password/reset', { token });
}

/** 执行重置密码。 */
export function resetPassword(token: string, newPassword: string) {
  return post<ResetPasswordResponse>('/api/account/password/reset', {
    token,
    newPassword,
  });
}
