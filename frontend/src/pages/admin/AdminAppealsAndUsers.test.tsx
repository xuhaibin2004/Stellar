import { describe, expect, it } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { server } from '@/test/msw/server';
import { renderWithProviders } from '@/test/utils';
import { useAuthStore } from '@/stores/authStore';
import { AdminAppealsPage } from './AdminAppealsPage';
import { AdminUsersPage } from './AdminUsersPage';
import { AdminLoginAuditsPage } from './AdminLoginAuditsPage';

function loginAs(role: 'MODERATOR' | 'ADMIN') {
  useAuthStore.getState().setSession({
    accessToken: `${role}-token`,
    refreshToken: `${role}-refresh`,
    user: {
      id: role === 'ADMIN' ? '1' : '2',
      username: role.toLowerCase(),
      nickname: role === 'ADMIN' ? '管理员' : '版主',
      avatarUrl: null,
      role,
      techTags: [],
    },
  });
}

describe('申诉审理、用户安全运维与全站登录审计', () => {
  it('USER_BAN 申诉对 MODERATOR 禁用提交，对 ADMIN 开放审理并展示联动恢复', async () => {
    const user = userEvent.setup();

    const banAppeal = {
      id: '9101',
      applicant: { id: '301', nickname: '申诉用户', avatarUrl: null },
      appealType: 'USER_BAN',
      targetType: 'USER',
      targetId: '301',
      contextId: null,
      targetTitle: '误封账号申诉',
      status: 'PENDING',
      restorationStatus: null,
      handledBy: null,
      handledAt: null,
      handleNote: null,
      createdAt: '2026-12-07T09:00:00+08:00',
    };

    const banAppealDetail = {
      ...banAppeal,
      reason: '当时账号可能被盗，已改密请求解封',
      evidenceUrls: ['/uploads/ev1.png'],
      originLog: {
        logId: '5001',
        operatorId: '99',
        reason: '疑似刷屏引流',
      },
      ownershipVerified: true,
      targetGone: false,
    };

    let resolved = false;

    server.use(
      http.get('*/api/admin/appeals/counts', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: { total: resolved ? 0 : 1, byType: { USER_BAN: resolved ? 0 : 1 } },
        }),
      ),
      http.get('*/api/admin/appeals', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            list: [
              resolved
                ? {
                    ...banAppeal,
                    status: 'APPROVED',
                    restorationStatus: 'RESTORED',
                    handledAt: '2026-12-07T10:00:00+08:00',
                  }
                : banAppeal,
            ],
            total: 1,
            page: 1,
            pageSize: 10,
          },
        }),
      ),
      http.get('*/api/admin/appeals/9101', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: resolved
            ? {
                ...banAppealDetail,
                status: 'APPROVED',
                restorationStatus: 'RESTORED',
                handledAt: '2026-12-07T10:00:00+08:00',
              }
            : banAppealDetail,
        }),
      ),
      http.post('*/api/admin/appeals/9101/resolve', () => {
        resolved = true;
        return HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            ...banAppeal,
            status: 'APPROVED',
            restorationStatus: 'RESTORED',
            handledAt: '2026-12-07T10:00:00+08:00',
          },
        });
      }),
    );

    // 1. 版主打开 USER_BAN 申诉详情
    loginAs('MODERATOR');
    const modRender = renderWithProviders(<AdminAppealsPage />);

    await waitFor(() => {
      expect(screen.getByText('误封账号申诉')).toBeInTheDocument();
    });
    await user.click(screen.getByRole('button', { name: '审理详情' }));

    await waitFor(() => {
      expect(
        screen.getByText('账号封禁申诉仅限管理员（ADMIN）审理'),
      ).toBeInTheDocument();
    });
    expect(
      screen.getByRole('button', { name: '提交审理结论' }),
    ).toBeDisabled();
    modRender.unmount();

    // 2. 切换为管理员可正常审理通过
    loginAs('ADMIN');
    renderWithProviders(<AdminAppealsPage />);

    await waitFor(() => {
      expect(screen.getByText('误封账号申诉')).toBeInTheDocument();
    });
    await user.click(screen.getByRole('button', { name: '审理详情' }));

    await waitFor(() => {
      expect(
        screen.getByRole('button', { name: '提交审理结论' }),
      ).toBeEnabled();
    });
    await user.click(screen.getByRole('button', { name: '提交审理结论' }));

    await waitFor(() => {
      expect(screen.getAllByText(/系统已自动恢复/).length).toBeGreaterThanOrEqual(
        1,
      );
    });
  });

  it('ADMIN 在 <UserSecurityDrawer /> 中触发强制 2FA 与强制下线并刷新安全视图', async () => {
    loginAs('ADMIN');
    const user = userEvent.setup();
    let totpRequired = false;
    let activeSessions = 3;

    server.use(
      http.get('*/api/admin/users', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            list: [
              {
                id: '501',
                username: 'alice',
                nickname: 'Alice',
                role: 'USER',
                status: 'ACTIVE',
                bannedUntil: null,
                mutedUntil: null,
                punishReason: null,
                postCount: 4,
                questionCount: 2,
                answerCount: 5,
                createdAt: '2026-12-01T10:00:00+08:00',
              },
            ],
            total: 1,
            page: 1,
            pageSize: 10,
          },
        }),
      ),
      http.get('*/api/admin/users/501/security', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            userId: '501',
            totpEnabled: true,
            totpRequired,
            totpEnabledAt: '2026-12-02T10:00:00+08:00',
            unusedRecoveryCodes: 8,
            activeSessions,
            emailVerified: true,
            status: 'ACTIVE',
          },
        }),
      ),
      http.put('*/api/admin/users/501/security/2fa/required', () => {
        totpRequired = true;
        return HttpResponse.json({
          code: 0,
          message: 'ok',
          data: { totpRequired: true, changed: true },
        });
      }),
      http.post('*/api/admin/users/501/security/force-logout', () => {
        activeSessions = 0;
        return HttpResponse.json({
          code: 0,
          message: 'ok',
          data: { revokedSessions: 3 },
        });
      }),
    );

    renderWithProviders(<AdminUsersPage />);

    await waitFor(() => {
      expect(screen.getByText('Alice')).toBeInTheDocument();
    });

    await user.click(screen.getByRole('button', { name: '安全运维' }));

    await waitFor(() => {
      expect(screen.getByText('3 台设备')).toBeInTheDocument();
    });

    await user.click(screen.getByRole('button', { name: '开启强制 2FA' }));
    await waitFor(() => {
      expect(screen.getByText('已开启强制')).toBeInTheDocument();
    });

    await user.click(screen.getByRole('button', { name: '强制下线' }));
    await user.click(screen.getByRole('button', { name: '确认强退' }));

    await waitFor(() => {
      expect(screen.getByText('0 台设备')).toBeInTheDocument();
    });
  });

  it('/admin/login-audits 勾选 unmatchedOnly 清空并禁用 userId 且携带正确参数', async () => {
    loginAs('ADMIN');
    const user = userEvent.setup();
    let lastParams: URLSearchParams | null = null;

    server.use(
      http.get('*/api/admin/login-audits', ({ request }) => {
        lastParams = new URL(request.url).searchParams;
        return HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            list: [
              {
                id: '7001',
                userId: null,
                accountMasked: 'gho***@x.com',
                result: 'FAILED',
                resultLabel: '登录失败',
                reason: 'BAD_CREDENTIALS',
                reasonLabel: '账号或密码不正确',
                ipMasked: '203.0.113.*',
                deviceLabel: 'Chrome · Windows',
                userAgent: 'Mozilla/5.0',
                createdAt: '2026-12-07T11:30:00+08:00',
              },
            ],
            total: 1,
            page: 1,
            pageSize: 10,
          },
        });
      }),
    );

    renderWithProviders(<AdminLoginAuditsPage />);

    await waitFor(() => {
      expect(screen.getByText('gho***@x.com')).toBeInTheDocument();
    });

    const userIdInput = screen.getByPlaceholderText('精确用户 ID');
    await user.type(userIdInput, '12345');
    expect(userIdInput).toHaveValue('12345');

    await user.click(
      screen.getByRole('checkbox', {
        name: /仅看未命中用户/,
      }),
    );
    expect(userIdInput).toBeDisabled();
    expect(userIdInput).toHaveValue('');

    await user.click(screen.getByRole('button', { name: '检索' }));

    await waitFor(() => {
      expect(lastParams?.get('unmatchedOnly')).toBe('true');
      expect(lastParams?.get('userId')).toBeNull();
    });
  });
});
