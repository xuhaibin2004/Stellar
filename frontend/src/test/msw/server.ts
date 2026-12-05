import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';

/**
 * MSW 默认 handlers：只放「所有测试都可能用到」的通用端点。
 * 具体用例在各自文件里用 server.use() 覆盖。
 */
export const handlers = [
  // 刷新令牌：默认成功，供 client 单测按需覆盖
  http.post('*/api/auth/refresh', () =>
    HttpResponse.json({
      code: 0,
      message: 'ok',
      data: {
        accessToken: 'new-access-token',
        refreshToken: 'new-refresh-token',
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
    }),
  ),
];

export const server = setupServer(...handlers);

export { http, HttpResponse };
