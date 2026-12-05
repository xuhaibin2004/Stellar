/**
 * 全站统一响应契约（与后端 common-api 对齐）。
 *
 * 硬约束：
 * - code === 0 表示成功；非 0 时 HTTP 状态码同步返回 4xx/5xx。
 * - data 在 code === 10001（参数校验失败）时为 Record<string, string> 字段级错误映射。
 */

/** 后端 ErrorCode 枚举的数值映射（分段：1xxxx 通用 / 2xxxx 用户与资源 / 3xxxx 上传与频控 / 5xxxx 兜底）。 */
export const ErrorCode = {
  SUCCESS: 0,

  // ===== 通用 =====
  VALIDATION_FAILED: 10001,
  BAD_CREDENTIALS: 10002,
  UNAUTHORIZED: 10003,
  FORBIDDEN: 10004,
  ACCOUNT_DISABLED: 10005,
  /** 禁言只限制内容创作，浏览与点赞收藏仍可用 */
  ACCOUNT_MUTED: 10006,
  TWO_FACTOR_INVALID: 10007,
  TWO_FACTOR_ENFORCED: 10008,
  OAUTH_AUTH_FAILED: 10009,

  // ===== 用户与资源 =====
  USERNAME_EXISTS: 20001,
  EMAIL_EXISTS: 20002,
  PHONE_EXISTS: 20003,
  NOT_FOUND: 20004,
  STATE_NOT_ALLOWED: 20005,
  DUPLICATE_REPORT: 20006,
  DUPLICATE_RESOURCE: 20007,
  INVALID_TOKEN: 20008,
  OAUTH_ALREADY_BOUND: 20009,
  OAUTH_EMAIL_CONFLICT: 20010,
  EMAIL_NOT_VERIFIED: 20011,
  REGISTER_CODE_INVALID: 20012,

  // ===== 上传与频控 =====
  INVALID_UPLOAD: 30001,
  TOO_MANY_REQUESTS: 30002,

  // ===== 兜底 =====
  INTERNAL_ERROR: 50000,
  OAUTH_PROVIDER_ERROR: 50001,
} as const;

export type ErrorCodeValue = (typeof ErrorCode)[keyof typeof ErrorCode];

/** 统一响应结构。 */
export interface ApiResponse<T> {
  code: number;
  message: string;
  data: T;
}

/**
 * 统一分页结构。
 * total / page / pageSize 为后端 int，JSON 返回数字（不是字符串）。
 */
export interface PageResult<T> {
  list: T[];
  total: number;
  /** 从 1 开始 */
  page: number;
  /** 默认 10，上限 50（搜索上限 20） */
  pageSize: number;
}

/**
 * 统一错误对象：业务码 + HTTP 状态码 + 字段级错误。
 * fieldErrors 仅在 code === 10001 且后端给出字段级明细时有值。
 */
export class ApiError extends Error {
  constructor(
    public readonly code: number,
    public readonly httpStatus: number,
    message: string,
    public readonly fieldErrors?: Record<string, string>,
  ) {
    super(message);
    this.name = 'ApiError';
  }
}

/** 分页查询通用入参。 */
export interface PageQuery {
  page?: number;
  pageSize?: number;
}

/**
 * 雪花 ID 序列化为 string（后端 JacksonConfig 全局把 Long 序列化为字符串）。
 * 前端所有业务 ID 一律声明为 string，禁止用 number 承载。
 */
export type Id = string;
