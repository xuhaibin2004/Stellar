import { describe, expect, it } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { server } from '@/test/msw/server';
import { renderWithProviders } from '@/test/utils';
import { useAuthStore } from '@/stores/authStore';
import { EmailConfirmPage } from './EmailConfirmPage';
import { AccountDeleteConfirmPage } from './AccountDeleteConfirmPage';

describe('公开确认落地页（GET 只读 + 显式点击 POST）', () => {
  it('/account/confirm 先 GET 展示信息，点击按钮后才发 POST 消费令牌', async () => {
    const user = userEvent.setup();
    let postCount = 0;

    server.use(
      http.get('*/api/account/email/confirm', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            valid: true,
            reason: null,
            purpose: 'CHANGE_EMAIL',
            email: 'n***@example.com',
            expiresAt: '2026-12-08T10:00:00+08:00',
          },
        }),
      ),
      http.post('*/api/account/email/confirm', () => {
        postCount += 1;
        return HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            purpose: 'CHANGE_EMAIL',
            email: 'n***@example.com',
            changed: true,
          },
        });
      }),
    );

    renderWithProviders(<EmailConfirmPage />, {
      initialEntries: ['/account/confirm?token=email-tok-1'],
    });

    await waitFor(() => {
      expect(screen.getByText('n***@example.com')).toBeInTheDocument();
    });
    expect(postCount).toBe(0);

    await user.click(screen.getByRole('button', { name: '确认换绑新邮箱' }));
    await waitFor(() => {
      expect(screen.getByText('新邮箱换绑成功')).toBeInTheDocument();
    });
    expect(postCount).toBe(1);
  });

  it('/account/delete-confirm 须先勾选不可逆确认后再点确认注销，成功清空登录态', async () => {
    const user = userEvent.setup();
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

    let postCount = 0;

    server.use(
      http.get('*/api/account/deletion/confirm', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            valid: true,
            reason: null,
            nicknameMasked: 'A*',
            expiresAt: '2026-12-08T10:00:00+08:00',
            used: false,
          },
        }),
      ),
      http.post('*/api/account/deletion/confirm', () => {
        postCount += 1;
        return HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            deleted: true,
            reason: null,
            emailMasked: 'a***@example.com',
          },
        });
      }),
    );

    renderWithProviders(<AccountDeleteConfirmPage />, {
      initialEntries: ['/account/delete-confirm?token=del-tok-1'],
    });

    await waitFor(() => {
      expect(screen.getByText('A*')).toBeInTheDocument();
    });
    expect(postCount).toBe(0);

    const confirmBtn = screen.getByRole('button', { name: '确认永久注销' });
    expect(confirmBtn).toBeDisabled();

    await user.click(screen.getByRole('checkbox'));
    expect(confirmBtn).toBeEnabled();

    await user.click(confirmBtn);

    await waitFor(() => {
      expect(screen.getByText('账号已永久注销')).toBeInTheDocument();
    });
    expect(postCount).toBe(1);
    expect(useAuthStore.getState().accessToken).toBeNull();
  });

  it('/account/delete-confirm 当 valid=false 时展示失效原因', async () => {
    server.use(
      http.get('*/api/account/deletion/confirm', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            valid: false,
            reason: 'EXPIRED',
            nicknameMasked: null,
            expiresAt: null,
            used: false,
          },
        }),
      ),
    );

    renderWithProviders(<AccountDeleteConfirmPage />, {
      initialEntries: ['/account/delete-confirm?token=expired-del-tok'],
    });

    await waitFor(() => {
      expect(screen.getByText('注销链接已失效')).toBeInTheDocument();
    });
    expect(screen.getByText(/该注销确认链接已过期/)).toBeInTheDocument();
  });
});
