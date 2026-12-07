import { ApiError, ErrorCode, type ApiResponse } from '@/types/api';
import { useAuthStore } from '@/stores/authStore';
import { getOrCreateDeviceId } from '@/utils/deviceId';

/**
 * 请求体类型。
 * 业务 DTO（interface）没有索引签名，不能直接赋给 Record<string, unknown>，
 * 因此这里用 object 承接，由 JSON.stringify 负责序列化。
 */
export type RequestBody = BodyInit | object | null | undefined;

/** 查询参数：接受任意对象，序列化时按值类型处理。 */
export type QueryParams = object;

export interface RequestOptions {
  method?: 'GET' | 'POST' | 'PUT' | 'DELETE' | 'PATCH';
  /** JSON 对象会被序列化；FormData / string 等原样透传 */
  body?: RequestBody;
  /** 查询参数，undefined / null / '' 的项会被剔除 */
  query?: QueryParams;
  headers?: Record<string, string>;
  signal?: AbortSignal;
  /** 跳过自动附加 Authorization（用于公开接口的显式声明） */
  skipAuth?: boolean;
  /**
   * 内部标记：已重放过一次，禁止再次重放（防止死循环）。
   * 业务方不应传入。
   */
  _retried?: boolean;
}

/**
 * 不应触发自动刷新的认证端点前缀。
 * 这些接口本身返回 401 属于业务语义（如密码错误、验证码错误），不是令牌过期。
 */
const AUTH_EXEMPT_PREFIXES = [
  '/api/auth/login',
  '/api/auth/refresh',
  '/api/auth/register',
  '/api/auth/2fa/',
  '/api/auth/oauth/',
];

/** 全局事件钩子：由 main.tsx 注入，避免 client 直接依赖 UI 库（便于单测）。 */
export interface ClientHooks {
  /** 全局错误提示（Toast） */
  onError?: (error: ApiError) => void;
  /** 登录态彻底失效时调用（清空 store + 跳转登录页） */
  onSessionExpired?: () => void;
}

let hooks: ClientHooks = {};

export function configureClient(next: ClientHooks): void {
  hooks = next;
}

/** 拼接查询串，剔除空值。 */
function buildQuery(query?: QueryParams): string {
  if (!query) return '';
  const params = new URLSearchParams();
  for (const [key, value] of Object.entries(query)) {
    if (value === undefined || value === null || value === '') continue;
    if (typeof value === 'object') continue;
    params.append(key, String(value));
  }
  const qs = params.toString();
  return qs ? `?${qs}` : '';
}

/** 判断该路径是否属于免刷新白名单。 */
function isAuthExempt(path: string): boolean {
  return AUTH_EXEMPT_PREFIXES.some((prefix) => path.startsWith(prefix));
}

/** 安全解析 JSON；空体（204）返回 undefined。 */
async function safeParseJson(response: Response): Promise<unknown> {
  if (response.status === 204) return undefined;
  const text = await response.text();
  if (!text) return undefined;
  try {
    return JSON.parse(text) as unknown;
  } catch {
    return undefined;
  }
}

// ============================================================================
// Single-Flight Refresh：并发安全的令牌轮换
// ============================================================================

/** 进行中的刷新 Promise；所有并发 401 必须复用它，严禁重复发起 POST /api/auth/refresh。 */
let refreshPromise: Promise<string> | null = null;

/**
 * 发起唯一一次刷新。
 *
 * 后端 Refresh Token 为单次消费轮换制：旧令牌重复提交会被判定为重放攻击，
 * 直接 401 并吊销整条会话族。因此这里必须保证全局同一时刻只有一次刷新请求。
 */
async function refreshAccessToken(): Promise<string> {
  const { refreshToken, setSession, clear } = useAuthStore.getState();
  if (!refreshToken) {
    throw new ApiError(ErrorCode.UNAUTHORIZED, 401, '登录已过期，请重新登录');
  }

  const deviceId = getOrCreateDeviceId();
  const headers: Record<string, string> = { 'Content-Type': 'application/json' };
  if (deviceId) {
    headers['X-Device-Id'] = deviceId;
  }

  const response = await fetch('/api/auth/refresh', {
    method: 'POST',
    headers,
    body: JSON.stringify({ refreshToken }),
  });

  const payload = (await safeParseJson(response)) as
    | ApiResponse<{
        accessToken: string;
        refreshToken: string;
        user: NonNullable<ReturnType<typeof useAuthStore.getState>['user']>;
      }>
    | undefined;

  if (!response.ok || !payload || payload.code !== ErrorCode.SUCCESS || !payload.data) {
    // 刷新失败：立即清空，避免残留旧 refreshToken 被再次提交触发重放吊销
    clear();
    const code = payload?.code ?? ErrorCode.UNAUTHORIZED;
    const message = payload?.message ?? '登录已过期，请重新登录';
    throw new ApiError(code, response.status, message);
  }

  const { accessToken, refreshToken: nextRefreshToken, user } = payload.data;
  // 原子更新三元组
  setSession({ accessToken, refreshToken: nextRefreshToken, user });
  return accessToken;
}

/**
 * 获取（或复用）进行中的刷新 Promise。
 * 保证 N 个并发 401 只发出 1 次刷新请求。
 *
 * @param tokenUsed 触发刷新的请求实际携带的 Authorization 头。
 *   用于「原子二次校验」：调用方在 await 读取响应体期间，
 *   token 可能已被其他并发请求刷新完毕，此时 refreshPromise 已清空；
 *   若不再校验就会拿已轮换的 refreshToken 再刷一次，
 *   轻则浪费一次轮换，重则触发后端令牌重放检测并吊销整条会话族。
 */
function singleFlightRefresh(tokenUsed?: string): Promise<string> {
  if (refreshPromise) return refreshPromise;

  // 原子二次校验：此处到 refreshPromise 赋值之间没有任何 await，
  // 因此在单线程事件循环中不会被插入其他刷新。
  const currentToken = useAuthStore.getState().accessToken;
  if (tokenUsed && currentToken && tokenUsed !== `Bearer ${currentToken}`) {
    // token 已被并发刷新，直接复用新 token，调用方据此重放
    return Promise.resolve(currentToken);
  }

  refreshPromise = refreshAccessToken().finally(() => {
    refreshPromise = null;
  });
  return refreshPromise;
}

/** 供外部模块（如 SSE 流重连）复用的单飞刷新入口。 */
export function ensureFreshAccessToken(tokenUsed?: string): Promise<string> {
  return singleFlightRefresh(tokenUsed);
}

/** 触发全局登录态失效回调；若宿主已注入回调则返回 true。 */
export function triggerSessionExpired(error?: ApiError): boolean {
  if (!hooks.onSessionExpired) return false;
  hooks.onSessionExpired();
  if (error) hooks.onError?.(error);
  return true;
}

/** 仅供测试使用：重置单飞状态。 */
export function __resetRefreshState(): void {
  refreshPromise = null;
}

// ============================================================================
// 核心请求
// ============================================================================

/** 把业务码翻译为用户可读提示（覆盖需要前端补充语义的错误码）。 */
function enhanceMessage(error: ApiError): ApiError {
  switch (error.code) {
    case ErrorCode.TOO_MANY_REQUESTS:
      return new ApiError(
        error.code,
        error.httpStatus,
        '操作过于频繁，请稍后再试',
        error.fieldErrors,
      );
    case ErrorCode.ACCOUNT_MUTED:
      return new ApiError(
        error.code,
        error.httpStatus,
        `${error.message}：当前仅限制发帖/提问/回答/评论，浏览与点赞收藏不受影响`,
        error.fieldErrors,
      );
    default:
      return error;
  }
}

function buildRequestHeaders(
  headers: Record<string, string>,
  skipAuth: boolean,
): Record<string, string> {
  const requestHeaders: Record<string, string> = { ...headers };
  const deviceId = getOrCreateDeviceId();
  if (deviceId && !requestHeaders['X-Device-Id']) {
    requestHeaders['X-Device-Id'] = deviceId;
  }
  if (!skipAuth) {
    const { accessToken } = useAuthStore.getState();
    if (accessToken) {
      requestHeaders['Authorization'] = `Bearer ${accessToken}`;
    }
  }
  return requestHeaders;
}

async function handleUnauthorizedResponse<T>(
  path: string,
  response: Response,
  tokenUsed: string | undefined,
  retried: boolean,
  replay: () => Promise<T>,
): Promise<{ retried: false } | { retried: true; result: T }> {
  if (response.status !== 401 || retried || isAuthExempt(path)) {
    return { retried: false };
  }

  const { accessToken: currentToken, refreshToken } = useAuthStore.getState();

  // 情形一：请求飞行期间 token 已被其他并发请求刷新 → 直接用新 token 重放，
  // 不得再发起刷新（否则会用已轮换的 refreshToken 多刷一次，放大重放风险）。
  if (tokenUsed && currentToken && tokenUsed !== `Bearer ${currentToken}`) {
    return { retried: true, result: await replay() };
  }

  // 情形二：token 确实过期且本地有 refreshToken → 单飞刷新后重放
  if (refreshToken) {
    const payload = (await safeParseJson(response.clone())) as
      | ApiResponse<unknown>
      | undefined;
    const code = payload?.code;

    // 仅在明确的 UNAUTHORIZED(10003) 时刷新；10002 密码错误 / 10007 验证码错误不刷新
    if (code === undefined || code === ErrorCode.UNAUTHORIZED) {
      try {
        // 传入本次请求实际使用的 token：若 await 读取响应体期间 token 已被并发刷新，
        // singleFlightRefresh 内部会直接返回新 token，不会再发一次刷新请求。
        await singleFlightRefresh(tokenUsed);
        return { retried: true, result: await replay() };
      } catch (refreshError) {
        const error =
          refreshError instanceof ApiError
            ? refreshError
            : new ApiError(
                ErrorCode.UNAUTHORIZED,
                401,
                '登录已过期，请重新登录',
              );
        hooks.onSessionExpired?.();
        hooks.onError?.(error);
        throw error;
      }
    }
  }

  return { retried: false };
}

function parseContentDispositionFilename(
  header: string | null,
  fallback: string,
): string {
  if (!header) return fallback;
  const utf8Match = /filename\*=UTF-8''([^;]+)/i.exec(header);
  if (utf8Match?.[1]) {
    try {
      return decodeURIComponent(utf8Match[1].trim().replace(/^["']|["']$/g, ''));
    } catch {
      // 忽略异常编码，回退普通 filename
    }
  }
  const quotedMatch = /filename="([^"]+)"/i.exec(header);
  if (quotedMatch?.[1]) return quotedMatch[1];
  const plainMatch = /filename=([^;]+)/i.exec(header);
  if (plainMatch?.[1]) return plainMatch[1].trim();
  return fallback;
}

/**
 * 统一请求入口。
 *
 * - 自动附加 Authorization: Bearer <accessToken> 与 X-Device-Id
 * - 401/10003 触发 Single-Flight 刷新并自动重放（每个原请求最多重放 1 次）
 * - 204 No Content 正常解析为 undefined
 * - 非 0 业务码抛 ApiError，10001 挂载 fieldErrors
 */
export async function request<T>(
  path: string,
  options: RequestOptions = {},
): Promise<T> {
  const {
    method = 'GET',
    body,
    query,
    headers = {},
    signal,
    skipAuth = false,
    _retried = false,
  } = options;

  const url = `${path}${buildQuery(query)}`;
  const isFormData = typeof FormData !== 'undefined' && body instanceof FormData;

  const requestHeaders = buildRequestHeaders(headers, skipAuth);
  if (!isFormData && body !== undefined && body !== null) {
    requestHeaders['Content-Type'] = 'application/json';
  }

  // 记录本次请求实际使用的 token，用于识别「请求飞行期间 token 已被刷新」的情形
  const tokenUsed = requestHeaders['Authorization'];

  const response = await fetch(url, {
    method,
    headers: requestHeaders,
    body:
      body === undefined || body === null
        ? undefined
        : isFormData || typeof body === 'string' || body instanceof Blob
          ? (body as BodyInit)
          : JSON.stringify(body),
    signal,
  });

  // 401 且属于令牌过期语义：尝试单飞刷新后重放
  const retryOutcome = await handleUnauthorizedResponse(
    path,
    response,
    tokenUsed,
    _retried,
    () => request<T>(path, { ...options, _retried: true }),
  );
  if (retryOutcome.retried) {
    return retryOutcome.result;
  }

  const payload = (await safeParseJson(response)) as
    | ApiResponse<T>
    | undefined;

  // 204 / 空体：直接返回 undefined
  if (payload === undefined) {
    if (response.ok) return undefined as T;
    const error = new ApiError(
      response.status,
      response.status,
      response.statusText || '请求失败',
    );
    hooks.onError?.(error);
    throw error;
  }

  if (!response.ok || payload.code !== ErrorCode.SUCCESS) {
    const code = payload.code ?? response.status;
    // 10001 参数校验失败：data 为字段级错误映射
    const fieldErrors =
      code === ErrorCode.VALIDATION_FAILED &&
      payload.data &&
      typeof payload.data === 'object'
        ? (payload.data as Record<string, string>)
        : undefined;

    const error = enhanceMessage(
      new ApiError(
        code,
        response.status,
        payload.message || '请求失败',
        fieldErrors,
      ),
    );
    hooks.onError?.(error);
    throw error;
  }

  return payload.data;
}

/** 二进制下载（携带 Authorization 与 X-Device-Id，并复用 Single-Flight Refresh）。 */
export async function downloadBlob(
  path: string,
  options: {
    query?: QueryParams;
    skipAuth?: boolean;
    fallbackFilename?: string;
    signal?: AbortSignal;
    _retried?: boolean;
  } = {},
): Promise<{ blob: Blob; filename: string; headers: Headers }> {
  const {
    query,
    skipAuth = false,
    fallbackFilename = 'download.bin',
    signal,
    _retried = false,
  } = options;

  const url = `${path}${buildQuery(query)}`;
  const requestHeaders = buildRequestHeaders({}, skipAuth);
  const tokenUsed = requestHeaders['Authorization'];

  const response = await fetch(url, {
    method: 'GET',
    headers: requestHeaders,
    signal,
  });

  const retryOutcome = await handleUnauthorizedResponse(
    path,
    response,
    tokenUsed,
    _retried,
    () => downloadBlob(path, { ...options, _retried: true }),
  );
  if (retryOutcome.retried) {
    return retryOutcome.result;
  }

  if (!response.ok) {
    const payload = (await safeParseJson(response)) as
      | ApiResponse<unknown>
      | undefined;
    const error = payload
      ? enhanceMessage(
          new ApiError(
            payload.code ?? response.status,
            response.status,
            payload.message || '下载失败',
          ),
        )
      : new ApiError(
          response.status,
          response.status,
          response.statusText || '下载失败',
        );
    hooks.onError?.(error);
    throw error;
  }

  const blob = await response.blob();
  const filename = parseContentDispositionFilename(
    response.headers.get('content-disposition'),
    fallbackFilename,
  );
  return { blob, filename, headers: response.headers };
}

/** 触发浏览器保存 Blob 文件并自动释放临时 URL。 */
export function triggerBlobDownload(blob: Blob, filename: string): void {
  const url = URL.createObjectURL(blob);
  const link = document.createElement('a');
  link.href = url;
  link.download = filename;
  document.body.appendChild(link);
  link.click();
  document.body.removeChild(link);
  URL.revokeObjectURL(url);
}

/** GET 快捷方法。 */
export function get<T>(
  path: string,
  query?: RequestOptions['query'],
  options?: Omit<RequestOptions, 'method' | 'query'>,
): Promise<T> {
  return request<T>(path, { ...options, method: 'GET', query });
}

/** POST 快捷方法。 */
export function post<T>(
  path: string,
  body?: RequestBody,
  options?: Omit<RequestOptions, 'method' | 'body'>,
): Promise<T> {
  return request<T>(path, { ...options, method: 'POST', body });
}

/** PUT 快捷方法。 */
export function put<T>(
  path: string,
  body?: RequestBody,
  options?: Omit<RequestOptions, 'method' | 'body'>,
): Promise<T> {
  return request<T>(path, { ...options, method: 'PUT', body });
}

/** DELETE 快捷方法（多数返回 204，解析为 undefined）。 */
export function del<T = void>(
  path: string,
  options?: Omit<RequestOptions, 'method'>,
): Promise<T> {
  return request<T>(path, { ...options, method: 'DELETE' });
}
