import { beforeEach, describe, expect, it } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { server } from '@/test/msw/server';
import { renderWithProviders } from '@/test/utils';
import { useAuthStore } from '@/stores/authStore';
import { ErrorCode } from '@/types/api';
import {
  OAUTH_INTENT_STORAGE_KEY,
  OAuthCallbackPage,
} from '@/pages/auth/OAuthCallbackPage';
import { LoginPage } from '@/pages/auth/LoginPage';
import { EmailPreferencesPage } from '@/pages/email/EmailPreferencesPage';

describe('OAuth 绑定回调、登录封禁申诉引导与邮件抑制警告', () => {
  beforeEach(() => {
    window.sessionStorage.clear();
  });

  it('OAuthCallbackPage 在 bind 意图下调用绑定接口并处理 409/20009 冲突', async () => {
    useAuthStore.getState().setSession({
      accessToken: 'token-1',
      refreshToken: 'refresh-1',
      user: {
        id: '1001',
        username: 'alice',
        nickname: 'Alice',
        avatarUrl: null,
        role: 'USER',
        techTags: [],
      },
    });
    window.sessionStorage.setItem(OAUTH_INTENT_STORAGE_KEY, 'bind');

    let bindCalled = 0;
    server.use(
      http.post('*/api/account/oauth/github/bind', () => {
        bindCalled += 1;
        return HttpResponse.json(
          {
            code: ErrorCode.OAUTH_ALREADY_BOUND,
            message: '该 GitHub 账号已绑定其他用户',
            data: null,
          },
          { status: 409 },
        );
      }),
    );

    renderWithProviders(<OAuthCallbackPage />, {
      initialEntries: ['/oauth/github/callback?code=c1&state=s1'],
    });

    await waitFor(() => {
      expect(screen.getByText('GitHub 绑定失败')).toBeInTheDocument();
    });
    expect(bindCalled).toBe(1);
    expect(window.sessionStorage.getItem(OAUTH_INTENT_STORAGE_KEY)).toBeNull();
    expect(
      screen.getByRole('link', { name: '返回账号安全设置' }),
    ).toHaveAttribute('href', '/settings/account');
  });

  it('LoginPage 收到 403/10005 账号封禁错误时直接展示前往封禁申诉入口', async () => {
    const user = userEvent.setup();
    server.use(
      http.post('*/api/auth/login', () =>
        HttpResponse.json(
          {
            code: ErrorCode.ACCOUNT_DISABLED,
            message: '账号已被封禁至 2026-12-31',
            data: null,
          },
          { status: 403 },
        ),
      ),
    );

    renderWithProviders(<LoginPage />);

    await user.type(screen.getByLabelText('账号'), 'banned_user');
    await user.type(screen.getByLabelText('密码'), 'pass1234');
    await user.click(screen.getByRole('button', { name: '登录' }));

    await waitFor(() => {
      expect(
        screen.getByRole('link', { name: /前往提交封禁申诉/ }),
      ).toHaveAttribute('href', '/appeals/ban');
    });
  });

  it('EmailPreferencesPage 在退信抑制激活时展示红色警告横幅', async () => {
    useAuthStore.getState().setSession({
      accessToken: 'token-1',
      refreshToken: 'refresh-1',
      user: {
        id: '1001',
        username: 'alice',
        nickname: 'Alice',
        avatarUrl: null,
        role: 'USER',
        techTags: [],
      },
    });

    server.use(
      http.get('*/api/emails/preferences', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            enabled: true,
            email: 'alice@example.com',
            emailAvailable: true,
            commentEnabled: true,
            mentionEnabled: true,
            qaEnabled: true,
            followEnabled: true,
            digestEnabled: true,
            quietEnabled: false,
            quietStart: '22:00',
            quietEnd: '08:00',
            lastSentAt: null,
          },
        }),
      ),
      http.get('*/api/emails/suppression', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            suppressed: true,
            reason: 'BOUNCE_PERMANENT',
            createdAt: '2026-12-06T12:00:00+08:00',
          },
        }),
      ),
    );

    renderWithProviders(<EmailPreferencesPage />);

    await waitFor(() => {
      expect(
        screen.getByText(/你的邮箱因永久退信（BOUNCE_PERMANENT）已被系统暂停投递/),
      ).toBeInTheDocument();
    });
  });
});
