import { describe, expect, it } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { server } from '@/test/msw/server';
import { renderWithProviders } from '@/test/utils';
import { useAuthStore } from '@/stores/authStore';
import { ErrorCode } from '@/types/api';
import type { AccountSecurityResponse } from '@/types/account';
import { AccountSecurityPage } from './AccountSecurityPage';

function seedAuth() {
  useAuthStore.getState().setSession({
    accessToken: 'token-123',
    refreshToken: 'refresh-123',
    user: {
      id: '1001',
      username: 'alice',
      nickname: 'Alice',
      avatarUrl: null,
      role: 'USER',
      techTags: [],
    },
  });
}

function makeSecurity(
  overrides: Partial<AccountSecurityResponse> = {},
): AccountSecurityResponse {
  return {
    email: 'alice@example.com',
    emailVerified: true,
    emailVerifiedAt: '2026-12-01T10:00:00+08:00',
    pendingEmail: null,
    pendingEmailExpiresAt: null,
    twoFactorEnabled: false,
    twoFactorEnabledAt: null,
    twoFactorPending: false,
    recoveryCodesRemaining: 0,
    hasPassword: true,
    oauthBindings: [],
    ...overrides,
  };
}

describe('pages/account/AccountSecurityPage', () => {
  it('正确区分 hasPassword=true（改密/换绑）与 hasPassword=false（首次设密/前置引导）', async () => {
    seedAuth();
    server.use(
      http.get('*/api/account/security', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: makeSecurity({ hasPassword: true }),
        }),
      ),
    );

    const view = renderWithProviders(<AccountSecurityPage />);

    await waitFor(() => {
      expect(screen.getByText('修改登录密码')).toBeInTheDocument();
    });
    expect(screen.getByLabelText('新邮箱地址')).toBeInTheDocument();
    view.unmount();

    server.use(
      http.get('*/api/account/security', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: makeSecurity({
            hasPassword: false,
            oauthBindings: [
              {
                provider: 'GITHUB',
                providerUsername: 'alice-gh',
                providerAvatarUrl: null,
                boundAt: '2026-12-01T10:00:00+08:00',
              },
            ],
          }),
        }),
      ),
    );

    renderWithProviders(<AccountSecurityPage />);

    await waitFor(() => {
      expect(screen.getByText('设置初始登录密码')).toBeInTheDocument();
    });
    expect(
      screen.getByText(/尚未设置本地登录密码，请在下方先设置初始密码后再发起邮箱换绑/),
    ).toBeInTheDocument();
    expect(
      screen.getByRole('button', { name: '解绑 GitHub' }),
    ).toBeDisabled();
  });

  it('开启 2FA 完整走通 setup → enable → 展示 10 个一次性恢复码弹窗', async () => {
    seedAuth();
    const user = userEvent.setup();
    const codes = Array.from({ length: 10 }, (_, idx) =>
      `REC${String(idx).padStart(4, '0')}-ABCD`,
    );

    server.use(
      http.get('*/api/account/security', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: makeSecurity({ twoFactorEnabled: false }),
        }),
      ),
      http.post('*/api/account/2fa/setup', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            secret: 'JBSWY3DPEHPK3PXP',
            otpauthUri: 'otpauth://totp/StellarLoft:alice?secret=JBSWY3DPEHPK3PXP',
            issuer: 'StellarLoft',
            account: 'alice',
            digits: 6,
            period: 30,
            algorithm: 'SHA1',
          },
        }),
      ),
      http.post('*/api/account/2fa/enable', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            enabled: true,
            enabledAt: '2026-12-07T11:00:00+08:00',
            recoveryCodes: codes,
            recoveryCodesRemaining: 10,
          },
        }),
      ),
    );

    renderWithProviders(<AccountSecurityPage />);

    await waitFor(() => {
      expect(screen.getByRole('tab', { name: '两步验证' })).toBeInTheDocument();
    });

    await user.click(screen.getByRole('tab', { name: '两步验证' }));
    await user.click(screen.getByRole('button', { name: '启用两步验证' }));

    await waitFor(() => {
      expect(screen.getByText('JBSWY3DPEHPK3PXP')).toBeInTheDocument();
    });

    await user.type(screen.getByLabelText('输入 6 位动态验证码'), '654321');
    await user.click(screen.getByRole('button', { name: '验证并启用' }));

    await waitFor(() => {
      expect(screen.getByText('请妥善保存两步验证恢复码')).toBeInTheDocument();
    });
    for (const code of codes) {
      expect(screen.getByText(code)).toBeInTheDocument();
    }

    const doneButton = screen.getByRole('button', { name: '我已安全保存，关闭' });
    expect(doneButton).toBeDisabled();
    await user.click(screen.getByRole('checkbox'));
    expect(doneButton).toBeEnabled();
  });

  it('关闭 2FA 遇到 409/10008（强制 2FA）展示不可自行关闭提示', async () => {
    seedAuth();
    const user = userEvent.setup();

    server.use(
      http.get('*/api/account/security', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: makeSecurity({
            twoFactorEnabled: true,
            twoFactorEnabledAt: '2026-12-01T10:00:00+08:00',
            recoveryCodesRemaining: 8,
          }),
        }),
      ),
      http.post('*/api/account/2fa/disable', () =>
        HttpResponse.json(
          {
            code: ErrorCode.TWO_FACTOR_ENFORCED,
            message: '当前角色或账号已被管理员强制启用两步验证',
            data: null,
          },
          { status: 409 },
        ),
      ),
    );

    renderWithProviders(<AccountSecurityPage />);

    await waitFor(() => {
      expect(screen.getByRole('tab', { name: '两步验证' })).toBeInTheDocument();
    });

    await user.click(screen.getByRole('tab', { name: '两步验证' }));
    await user.click(screen.getByRole('button', { name: '关闭两步验证' }));

    await user.type(screen.getByLabelText('当前密码'), 'pass1234');
    await user.type(screen.getByLabelText('6 位动态码或恢复码'), '123456');
    await user.click(screen.getByRole('button', { name: '确认关闭' }));

    await waitFor(() => {
      expect(
        screen.getByText(/当前账号已被管理员启用强制两步验证，不能自行关闭两步验证/),
      ).toBeInTheDocument();
    });
  });

  it('设备列表正确标识当前设备并支持下线全部其它设备', async () => {
    seedAuth();
    const user = userEvent.setup();
    let revokedOthersCalled = false;

    server.use(
      http.get('*/api/account/security', () =>
        HttpResponse.json({ code: 0, message: 'ok', data: makeSecurity() }),
      ),
      http.get('*/api/account/sessions', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            total: 2,
            items: [
              {
                id: '501',
                deviceLabel: 'Chrome · Windows',
                userAgent: 'Mozilla/5.0 Chrome/131',
                ipMasked: '192.168.1.*',
                createdAt: '2026-12-06T09:00:00+08:00',
                lastUsedAt: '2026-12-07T10:00:00+08:00',
                expiresAt: '2026-12-20T09:00:00+08:00',
                current: true,
              },
              {
                id: '502',
                deviceLabel: 'Safari · macOS',
                userAgent: 'Mozilla/5.0 Safari/17',
                ipMasked: '10.0.0.*',
                createdAt: '2026-12-05T08:00:00+08:00',
                lastUsedAt: null,
                expiresAt: '2026-12-19T08:00:00+08:00',
                current: false,
              },
            ],
          },
        }),
      ),
      http.delete('*/api/account/sessions', () => {
        revokedOthersCalled = true;
        return HttpResponse.json({
          code: 0,
          message: 'ok',
          data: { revokedCount: 1 },
        });
      }),
    );

    renderWithProviders(<AccountSecurityPage />);

    await waitFor(() => {
      expect(screen.getByRole('tab', { name: '登录设备' })).toBeInTheDocument();
    });

    await user.click(screen.getByRole('tab', { name: '登录设备' }));

    await waitFor(() => {
      expect(screen.getByText('Chrome · Windows')).toBeInTheDocument();
    });
    expect(screen.getByText('当前设备')).toBeInTheDocument();
    expect(screen.getByText('Safari · macOS')).toBeInTheDocument();
    // 只有非当前设备有独立「下线」按钮
    expect(screen.getAllByRole('button', { name: '下线' })).toHaveLength(1);

    await user.click(screen.getByRole('button', { name: '下线全部其它设备' }));
    await user.click(screen.getByRole('button', { name: '确认下线' }));

    await waitFor(() => {
      expect(revokedOthersCalled).toBe(true);
    });
  });
});
