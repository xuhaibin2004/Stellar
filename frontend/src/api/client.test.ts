import { describe, expect, it, vi } from 'vitest';
import { http, HttpResponse } from 'msw';
import { server } from '@/test/msw/server';
import { request, downloadBlob, __resetRefreshState } from './client';
import { useAuthStore } from '@/stores/authStore';
import { ApiError, ErrorCode } from '@/types/api';
import {
  __resetMemoryDeviceId,
  DEVICE_ID_STORAGE_KEY,
  getOrCreateDeviceId,
} from '@/utils/deviceId';

/** 写入一个已登录态。 */
function seedSession(refreshToken = 'seed-refresh-token') {
  useAuthStore.getState().setSession({
    accessToken: 'expired-access-token',
    refreshToken,
    user: {
      id: '1001',
      username: 'tester',
      nickname: '测试用户',
      avatarUrl: null,
      role: 'USER',
      techTags: [],
    },
  });
}

/** 401/10003 响应体。 */
function unauthorized() {
  return HttpResponse.json(
    { code: ErrorCode.UNAUTHORIZED, message: '登录态无效或已过期', data: null },
    { status: 401 },
  );
}

describe('api/client — Single-Flight Token 刷新', () => {
  it('并发 5 个请求同时 401 时，仅发出 1 次 refresh，且全部用新 Token 重放成功', async () => {
    seedSession();

    let refreshCallCount = 0;
    /** 记录每个业务请求收到的 Authorization，用于验证重放用的是新 Token。 */
    const authHeaders: string[] = [];

    server.use(
      http.post('*/api/auth/refresh', () => {
        refreshCallCount += 1;
        return HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            accessToken: 'fresh-access-token',
            refreshToken: 'rotated-refresh-token',
            tokenType: 'Bearer',
            expiresIn: 1800,
            user: {
              id: '1001',
              username: 'tester',
              nickname: '测试用户',
              avatarUrl: null,
              role: 'USER',
              techTags: [],
            },
            twoFactorRequired: false,
            challengeToken: null,
            challengeExpiresIn: 0,
            usedRecoveryCode: false,
            recoveryCodesRemaining: null,
            twoFactorEnrollRequired: false,
          },
        });
      }),
      // 第一次带旧 Token 返回 401，重放时带新 Token 返回成功
      http.get('*/api/posts/:id', ({ request: req }) => {
        const auth = req.headers.get('Authorization') ?? '';
        authHeaders.push(auth);
        if (auth === 'Bearer expired-access-token') {
          return unauthorized();
        }
        return HttpResponse.json({
          code: 0,
          message: 'ok',
          data: { id: req.url.split('/').pop() },
        });
      }),
    );

    const results = await Promise.all([
      request<{ id: string }>('/api/posts/1'),
      request<{ id: string }>('/api/posts/2'),
      request<{ id: string }>('/api/posts/3'),
      request<{ id: string }>('/api/posts/4'),
      request<{ id: string }>('/api/posts/5'),
    ]);

    // 核心断言：全局只刷新一次
    expect(refreshCallCount).toBe(1);

    // 5 个原请求全部重放成功
    expect(results.map((r) => r.id)).toEqual(['1', '2', '3', '4', '5']);

    // 重放请求必须携带新 Token
    const replays = authHeaders.filter((h) => h === 'Bearer fresh-access-token');
    expect(replays).toHaveLength(5);

    // authStore 原子更新为轮换后的三元组
    const state = useAuthStore.getState();
    expect(state.accessToken).toBe('fresh-access-token');
    expect(state.refreshToken).toBe('rotated-refresh-token');
    expect(state.user?.username).toBe('tester');
  });

  it('refresh 失败时清空 authStore，且不陷入无限重试', async () => {
    seedSession();

    let refreshCallCount = 0;
    let businessCallCount = 0;

    server.use(
      http.post('*/api/auth/refresh', () => {
        refreshCallCount += 1;
        return HttpResponse.json(
          { code: ErrorCode.UNAUTHORIZED, message: '刷新令牌无效', data: null },
          { status: 401 },
        );
      }),
      http.get('*/api/posts/:id', () => {
        businessCallCount += 1;
        return unauthorized();
      }),
    );

    await expect(request('/api/posts/1')).rejects.toBeInstanceOf(ApiError);

    // 只刷新一次、原请求只发一次（未重放，因刷新已失败）
    expect(refreshCallCount).toBe(1);
    expect(businessCallCount).toBe(1);

    // 登录态必须被清空，避免残留旧 refreshToken 触发后端重放吊销
    const state = useAuthStore.getState();
    expect(state.accessToken).toBeNull();
    expect(state.refreshToken).toBeNull();
    expect(state.user).toBeNull();
  });

  it('单请求最多重放 1 次：重放后仍 401 不会死循环', async () => {
    seedSession();

    let businessCallCount = 0;

    server.use(
      http.get('*/api/posts/:id', () => {
        businessCallCount += 1;
        return unauthorized();
      }),
    );

    await expect(request('/api/posts/1')).rejects.toBeInstanceOf(ApiError);

    // 首次 + 1 次重放 = 2 次，不会无限循环
    expect(businessCallCount).toBe(2);
  });

  it('无 refreshToken 时不发起刷新，直接抛 401', async () => {
    let refreshCallCount = 0;

    server.use(
      http.post('*/api/auth/refresh', () => {
        refreshCallCount += 1;
        return HttpResponse.json({ code: 0, message: 'ok', data: {} });
      }),
      http.get('*/api/posts/:id', () => unauthorized()),
    );

    await expect(request('/api/posts/1')).rejects.toMatchObject({
      code: ErrorCode.UNAUTHORIZED,
    });
    expect(refreshCallCount).toBe(0);
  });

  it('认证端点自身返回 401 时不触发刷新', async () => {
    seedSession();

    let refreshCallCount = 0;

    server.use(
      http.post('*/api/auth/refresh', () => {
        refreshCallCount += 1;
        return HttpResponse.json({ code: 0, message: 'ok', data: {} });
      }),
      // 密码错误属于业务语义，不是令牌过期
      http.post('*/api/auth/login', () =>
        HttpResponse.json(
          { code: ErrorCode.BAD_CREDENTIALS, message: '账号或密码错误', data: null },
          { status: 401 },
        ),
      ),
    );

    await expect(
      request('/api/auth/login', {
        method: 'POST',
        body: { account: 'x', password: 'y' },
      }),
    ).rejects.toMatchObject({ code: ErrorCode.BAD_CREDENTIALS });

    expect(refreshCallCount).toBe(0);
  });
});

describe('api/client — 响应解析', () => {
  it('204 No Content 正常解析为 undefined', async () => {
    server.use(
      http.delete('*/api/posts/:id', () => new HttpResponse(null, { status: 204 })),
    );

    const result = await request<void>('/api/posts/1', { method: 'DELETE' });
    expect(result).toBeUndefined();
  });

  it('400/10001 的字段级错误完整挂载到 ApiError.fieldErrors', async () => {
    server.use(
      http.post('*/api/auth/register', () =>
        HttpResponse.json(
          {
            code: ErrorCode.VALIDATION_FAILED,
            message: '参数校验失败',
            data: {
              username: '用户名格式不正确',
              emailCode: '验证码不正确或已过期',
            },
          },
          { status: 400 },
        ),
      ),
    );

    await expect(
      request('/api/auth/register', { method: 'POST', body: {} }),
    ).rejects.toMatchObject({
      code: ErrorCode.VALIDATION_FAILED,
      httpStatus: 400,
      fieldErrors: {
        username: '用户名格式不正确',
        emailCode: '验证码不正确或已过期',
      },
    });
  });

  it('30002 频控错误转成可读提示', async () => {
    server.use(
      http.post('*/api/auth/register/email-code', () =>
        HttpResponse.json(
          { code: ErrorCode.TOO_MANY_REQUESTS, message: '请求过于频繁', data: null },
          { status: 429 },
        ),
      ),
    );

    await expect(
      request('/api/auth/register/email-code', {
        method: 'POST',
        body: { email: 'a@b.com' },
      }),
    ).rejects.toMatchObject({
      code: ErrorCode.TOO_MANY_REQUESTS,
      message: '操作过于频繁，请稍后再试',
    });
  });

  it('10006 禁言错误补充「浏览与点赞收藏不受影响」说明', async () => {
    server.use(
      http.post('*/api/posts', () =>
        HttpResponse.json(
          { code: ErrorCode.ACCOUNT_MUTED, message: '账号已被禁言', data: null },
          { status: 403 },
        ),
      ),
    );

    await expect(
      request('/api/posts', { method: 'POST', body: {} }),
    ).rejects.toMatchObject({
      code: ErrorCode.ACCOUNT_MUTED,
      message: expect.stringContaining('浏览与点赞收藏不受影响'),
    });
  });

  it('自动附加 Authorization 请求头', async () => {
    useAuthStore.getState().setSession({
      accessToken: 'my-token',
      refreshToken: 'r',
      user: {
        id: '1',
        username: 'u',
        nickname: 'n',
        avatarUrl: null,
        role: 'USER',
        techTags: [],
      },
    });

    let seen: string | null = null;
    server.use(
      http.get('*/api/users/me', ({ request: req }) => {
        seen = req.headers.get('Authorization');
        return HttpResponse.json({ code: 0, message: 'ok', data: { id: '1' } });
      }),
    );

    await request('/api/users/me');
    expect(seen).toBe('Bearer my-token');
  });

  it('刷新完成后才收到 401 的请求，直接用新 Token 重放而不再刷新', async () => {
    seedSession();
    __resetRefreshState();

    let refreshCallCount = 0;
    let resolveRefresh: (() => void) | undefined;
    const gate = new Promise<void>((resolve) => {
      resolveRefresh = resolve;
    });

    server.use(
      http.post('*/api/auth/refresh', async () => {
        refreshCallCount += 1;
        // 模拟慢刷新，放大并发窗口
        await gate;
        return HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            accessToken: 'fresh-access-token',
            refreshToken: 'rotated-refresh-token',
            tokenType: 'Bearer',
            expiresIn: 1800,
            user: {
              id: '1001',
              username: 'tester',
              nickname: '测试用户',
              avatarUrl: null,
              role: 'USER',
              techTags: [],
            },
            twoFactorRequired: false,
            challengeToken: null,
            challengeExpiresIn: 0,
            usedRecoveryCode: false,
            recoveryCodesRemaining: null,
            twoFactorEnrollRequired: false,
          },
        });
      }),
      http.get('*/api/posts/:id', ({ request: req }) => {
        const auth = req.headers.get('Authorization') ?? '';
        if (auth === 'Bearer expired-access-token') return unauthorized();
        return HttpResponse.json({ code: 0, message: 'ok', data: { ok: true } });
      }),
    );

    // 先发一个触发刷新
    const first = request('/api/posts/1');
    // 等待微任务让第一个请求进入刷新流程
    await vi.waitFor(() => expect(refreshCallCount).toBe(1));

    // 刷新进行中再并发两个（它们仍携带旧 token 起飞）
    const second = request('/api/posts/2');
    const third = request('/api/posts/3');

    resolveRefresh?.();

    const results = await Promise.all([first, second, third]);

    // 关键断言：仍只刷新一次。
    // 慢请求收到 401 时 token 已被刷新，必须直接用新 token 重放，
    // 不得拿已轮换的 refreshToken 再刷一次（会放大令牌重放风险）。
    expect(refreshCallCount).toBe(1);
    expect(results).toHaveLength(3);
  });

  it('所有业务请求与 refresh 刷新请求均自动携带同一 X-Device-Id 请求头', async () => {
    window.localStorage.clear();
    __resetMemoryDeviceId();
    const expectedDeviceId = getOrCreateDeviceId();
    expect(window.localStorage.getItem(DEVICE_ID_STORAGE_KEY)).toBe(
      expectedDeviceId,
    );

    seedSession();

    const seenHeaders: { endpoint: string; deviceId: string | null }[] = [];

    server.use(
      http.get('*/api/account/sessions', ({ request: req }) => {
        seenHeaders.push({
          endpoint: 'sessions',
          deviceId: req.headers.get('X-Device-Id'),
        });
        if (req.headers.get('Authorization') === 'Bearer expired-access-token') {
          return unauthorized();
        }
        return HttpResponse.json({
          code: 0,
          message: 'ok',
          data: { items: [], total: 0 },
        });
      }),
      http.post('*/api/auth/refresh', ({ request: req }) => {
        seenHeaders.push({
          endpoint: 'refresh',
          deviceId: req.headers.get('X-Device-Id'),
        });
        return HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            accessToken: 'fresh-access-token',
            refreshToken: 'rotated-refresh-token',
            tokenType: 'Bearer',
            expiresIn: 1800,
            user: {
              id: '1001',
              username: 'tester',
              nickname: '测试用户',
              avatarUrl: null,
              role: 'USER',
              techTags: [],
            },
            twoFactorRequired: false,
            challengeToken: null,
            challengeExpiresIn: 0,
            usedRecoveryCode: false,
            recoveryCodesRemaining: null,
            twoFactorEnrollRequired: false,
          },
        });
      }),
    );

    await request('/api/account/sessions');

    expect(seenHeaders).toEqual([
      { endpoint: 'sessions', deviceId: expectedDeviceId },
      { endpoint: 'refresh', deviceId: expectedDeviceId },
      { endpoint: 'sessions', deviceId: expectedDeviceId },
    ]);
  });

  it('downloadBlob 携带 Authorization 与 X-Device-Id 并解析 Content-Disposition 文件名', async () => {
    seedSession();
    let seenAuth: string | null = null;
    let seenDevice: string | null = null;

    server.use(
      http.get('*/api/account/export/download', ({ request: req }) => {
        seenAuth = req.headers.get('Authorization');
        seenDevice = req.headers.get('X-Device-Id');
        return new HttpResponse(new Uint8Array([80, 75, 3, 4]), {
          status: 200,
          headers: {
            'Content-Type': 'application/octet-stream',
            'Content-Disposition':
              'attachment; filename="stellarloft-export-9001.zip"',
          },
        });
      }),
    );

    const { blob, filename } = await downloadBlob('/api/account/export/download');
    expect(seenAuth).toBe('Bearer expired-access-token');
    expect(seenDevice).toBeTruthy();
    expect(filename).toBe('stellarloft-export-9001.zip');
    expect(blob.size).toBe(4);
  });
});
