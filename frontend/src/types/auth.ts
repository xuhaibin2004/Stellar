import type { Id } from './api';

/** 用户角色。 */
export type UserRole = 'USER' | 'MODERATOR' | 'ADMIN';

/** 登录成功后的用户摘要（identity-service LoginUserResponse）。 */
export interface LoginUser {
  id: Id;
  username: string;
  nickname: string;
  avatarUrl: string | null;
  role: UserRole;
  techTags: string[];
}

/**
 * 登录 / 刷新响应（identity-service LoginResponse）。
 *
 * 三态分支：
 * - 态 A 正常成功：twoFactorRequired === false，token 与 user 有值。
 * - 态 B 常规 2FA：twoFactorRequired === true && twoFactorEnrollRequired === false，token 与 user 均为 null。
 * - 态 C 强制 2FA 注册：两个布尔同时为 true，仍不签发任何 token。
 */
export interface LoginResponse {
  accessToken: string | null;
  refreshToken: string | null;
  tokenType: string | null;
  /** int，JSON 返回数字 */
  expiresIn: number;
  user: LoginUser | null;
  twoFactorRequired: boolean;
  challengeToken: string | null;
  /** int，JSON 返回数字 */
  challengeExpiresIn: number;
  usedRecoveryCode: boolean;
  recoveryCodesRemaining: number | null;
  twoFactorEnrollRequired: boolean;
}

/**
 * 发送注册邮箱验证码响应（RegisterEmailCodeResponse）。
 *
 * 高危易错点：expiresInSeconds / resendAfterSeconds 后端为基本型 long，
 * 经全局 Long→string 序列化后 JSON 返回字符串（如 "60"），
 * 前端做倒计时必须先 Number() 转换。
 */
export interface RegisterEmailCodeResponse {
  sent: boolean;
  expiresInSeconds: string;
  resendAfterSeconds: string;
}

/** 邮箱验证码注册响应（不自动登录）。 */
export interface RegisterResponse {
  id: Id;
  username: string;
}

/** 强制 2FA 注册：生成密钥（POST /api/auth/2fa/enroll/setup）。 */
export interface TwoFactorEnrollSetup {
  secret: string;
  otpauthUri: string;
  issuer: string;
  account: string;
  digits: number;
  period: number;
  algorithm: string;
}

/**
 * 强制 2FA 注册确认响应（TwoFactorEnrollEnableResponse）。
 * 与 LoginResponse 成功形状逐字段一致，额外带一次性恢复码明文。
 */
export interface TwoFactorEnrollEnableResponse {
  accessToken: string;
  refreshToken: string;
  tokenType: string;
  expiresIn: number;
  user: LoginUser;
  twoFactorRequired: boolean;
  twoFactorEnrollRequired: boolean;
  challengeToken: string | null;
  challengeExpiresIn: number;
  usedRecoveryCode: boolean;
  recoveryCodesRemaining: number | null;
  /** 10 个恢复码明文，仅此一次返回 */
  recoveryCodes: string[];
}

/** 已启用 OAuth 平台。 */
export interface OAuthProvider {
  provider: string;
  enabled: boolean;
}

/** GitHub 授权链接。 */
export interface OAuthAuthorizeResponse {
  provider: string;
  authorizeUrl: string;
  state: string;
  expiresIn: number;
}

/** 校验重置密码令牌。 */
export interface ResetTokenValidation {
  valid: boolean;
  reason?: string;
  email?: string;
  expiresAt?: string;
}

/** 执行重置密码响应（字段以后端 ResetPasswordResponse 为准）。 */
export interface ResetPasswordResponse {
  reset: boolean;
}

/** 注册请求体（不传 phone）。 */
export interface RegisterRequest {
  username: string;
  email: string;
  emailCode: string;
  password: string;
}

/** 登录请求体。 */
export interface LoginRequest {
  account: string;
  password: string;
}
