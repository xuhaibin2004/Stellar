import { describe, expect, it, vi } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { server } from '@/test/msw/server';
import { renderWithProviders } from '@/test/utils';
import { useAuthStore } from '@/stores/authStore';
import { AdminLogsPage } from './AdminLogsPage';
import { AdminSuppressionsPage } from './AdminSuppressionsPage';

function loginAdmin() {
  useAuthStore.getState().setSession({
    accessToken: 'admin-bearer-xyz',
    refreshToken: 'admin-refresh',
    user: {
      id: '1',
      username: 'admin',
      nickname: '系统管理员',
      avatarUrl: null,
      role: 'ADMIN',
      techTags: [],
    },
  });
}

describe('Phase 4B Batch 5：治理审计日志导出与邮件退信抑制名单', () => {
  it('/admin/logs 联动限制 targetId、支持系统操作人 0 并携带 Bearer 下载 CSV/JSONL', async () => {
    loginAdmin();
    const user = userEvent.setup();

    let seenAuthHeader: string | null = null;
    let seenExportParams: URLSearchParams | null = null;

    const origCreateObjectUrl = URL.createObjectURL;
    const origRevokeObjectUrl = URL.revokeObjectURL;
    const createObjectUrlSpy = vi.fn(() => 'blob:mock-url');
    const revokeObjectUrlSpy = vi.fn();
    Object.defineProperty(URL, 'createObjectURL', {
      configurable: true,
      writable: true,
      value: createObjectUrlSpy,
    });
    Object.defineProperty(URL, 'revokeObjectURL', {
      configurable: true,
      writable: true,
      value: revokeObjectUrlSpy,
    });
    const clickSpy = vi
      .spyOn(HTMLAnchorElement.prototype, 'click')
      .mockImplementation(() => {});

    server.use(
      http.get('*/api/admin/logs', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            list: [
              {
                id: '801',
                operator: { id: '0', nickname: '系统自动', avatarUrl: null },
                action: 'USER_AUTO_UNBAN',
                targetType: 'USER',
                targetId: '405',
                detail: '封禁到期自动解封',
                createdAt: '2026-12-07T08:00:00+08:00',
                status: 'FAILED',
                error: 'identity 服务超时（对账重试待确认）',
              },
            ],
            total: 1,
            page: 1,
            pageSize: 10,
          },
        }),
      ),
      http.get('*/api/admin/logs/export', ({ request }) => {
        seenAuthHeader = request.headers.get('Authorization');
        seenExportParams = new URL(request.url).searchParams;
        const fmt = seenExportParams.get('format') ?? 'csv';
        return new HttpResponse(
          fmt === 'jsonl' ? '{"id":"801"}\n' : 'id,action\n801,USER_AUTO_UNBAN\n',
          {
            status: 200,
            headers: {
              'Content-Type':
                fmt === 'jsonl'
                  ? 'application/x-ndjson;charset=UTF-8'
                  : 'text/csv;charset=UTF-8',
              'Content-Disposition': `attachment; filename="moderation-logs-test.${fmt}"`,
              'X-Export-Count': '1',
              'X-Export-Truncated': 'false',
            },
          },
        );
      }),
    );

    try {
      renderWithProviders(<AdminLogsPage />);
      expect(await screen.findByText(/封禁到期自动解封/)).toBeInTheDocument();
      expect(
        screen.getByText(/identity 服务超时/),
      ).toBeInTheDocument();

      // 未选定 targetType 时 targetId 禁用
      const targetIdInput = screen.getByLabelText(/目标 ID/);
      expect(targetIdInput).toBeDisabled();

      await user.selectOptions(screen.getByLabelText('目标类型'), 'USER');
      expect(targetIdInput).toBeEnabled();
      await user.type(targetIdInput, '405');
      await user.click(screen.getByRole('button', { name: /填 0（系统任务）/ }));
      expect(screen.getByLabelText(/操作人 ID/)).toHaveValue('0');

      // 导出 CSV 与 JSONL 均携带 Bearer Token 与筛选参数
      await user.click(screen.getByRole('button', { name: '导出 CSV' }));
      await waitFor(() => {
        expect(seenAuthHeader).toBe('Bearer admin-bearer-xyz');
        expect(seenExportParams?.get('format')).toBe('csv');
        expect(seenExportParams?.get('targetType')).toBe('USER');
        expect(seenExportParams?.get('targetId')).toBe('405');
        expect(seenExportParams?.get('operatorId')).toBe('0');
        expect(createObjectUrlSpy).toHaveBeenCalledTimes(1);
      });

      await user.click(screen.getByRole('button', { name: '导出 JSONL' }));
      await waitFor(() => {
        expect(seenExportParams?.get('format')).toBe('jsonl');
        expect(createObjectUrlSpy).toHaveBeenCalledTimes(2);
      });
    } finally {
      clickSpy.mockRestore();
      Object.defineProperty(URL, 'createObjectURL', {
        configurable: true,
        writable: true,
        value: origCreateObjectUrl,
      });
      Object.defineProperty(URL, 'revokeObjectURL', {
        configurable: true,
        writable: true,
        value: origRevokeObjectUrl,
      });
    }
  });

  it('/admin/suppressions 二次确认解除抑制并刷新列表', async () => {
    loginAdmin();
    const user = userEvent.setup();
    let list = [
      {
        id: '99',
        maskedEmail: 'b***@example.com',
        userId: '202',
        reason: 'BOUNCE_PERMANENT',
        outboxId: '777',
        createdAt: '2026-12-06T12:00:00+08:00',
      },
    ];
    let deletedId: string | null = null;

    server.use(
      http.get('*/api/admin/suppressions', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: { list, total: list.length, page: 1, pageSize: 20 },
        }),
      ),
      http.delete('*/api/admin/suppressions/:id', ({ params }) => {
        deletedId = String(params.id);
        list = [];
        return HttpResponse.json({
          code: 0,
          message: 'ok',
          data: { released: true },
        });
      }),
    );

    renderWithProviders(<AdminSuppressionsPage />);
    expect(await screen.findByText('b***@example.com')).toBeInTheDocument();
    expect(screen.getByText('永久硬退信')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: '解除抑制' }));
    expect(
      screen.getByText(/解除后系统将恢复向该邮箱投递邮件/),
    ).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: '确认解除抑制' }));
    await waitFor(() => {
      expect(deletedId).toBe('99');
      expect(
        screen.getByText('当前无受抑制的邮箱地址'),
      ).toBeInTheDocument();
    });
  });
});
