import { describe, expect, it } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { server } from '@/test/msw/server';
import { renderWithProviders } from '@/test/utils';
import { UnsubscribePage } from './UnsubscribePage';

describe('pages/email/UnsubscribePage', () => {
  it('挂载时只发起 GET 校验而不自动消费令牌，点击按钮后才发 POST 退订', async () => {
    const user = userEvent.setup();
    let getCalled = 0;
    let postCalled = 0;
    let submittedScope: string | null = null;

    server.use(
      http.get('*/api/emails/unsubscribe', () => {
        getCalled += 1;
        return HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            valid: true,
            category: 'COMMENT',
            categoryLabel: '评论与回复',
            emailMasked: 'a***@example.com',
            alreadyUsed: false,
          },
        });
      }),
      http.post('*/api/emails/unsubscribe', async ({ request }) => {
        postCalled += 1;
        const body = (await request.json()) as { token: string; scope: string };
        submittedScope = body.scope;
        return HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            unsubscribed: true,
            category: 'COMMENT',
            scope: body.scope,
            reason: null,
          },
        });
      }),
    );

    renderWithProviders(<UnsubscribePage />, {
      initialEntries: ['/unsubscribe?token=unsub-tok-1'],
    });

    await waitFor(() => {
      expect(screen.getByText('a***@example.com')).toBeInTheDocument();
    });

    expect(getCalled).toBe(1);
    expect(postCalled).toBe(0);

    await user.click(
      screen.getByRole('button', { name: '仅退订【评论与回复】邮件' }),
    );

    await waitFor(() => {
      expect(screen.getByText('退订成功')).toBeInTheDocument();
    });
    expect(postCalled).toBe(1);
    expect(submittedScope).toBe('CATEGORY');
  });

  it('链接失效或已使用时展示友好提示与邮件偏好入口', async () => {
    server.use(
      http.get('*/api/emails/unsubscribe', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            valid: false,
            category: null,
            categoryLabel: null,
            emailMasked: null,
            alreadyUsed: false,
          },
        }),
      ),
    );

    renderWithProviders(<UnsubscribePage />, {
      initialEntries: ['/unsubscribe?token=bad-tok'],
    });

    await waitFor(() => {
      expect(screen.getByText('链接无效或已过期')).toBeInTheDocument();
    });
    expect(
      screen.getByRole('link', { name: '前往邮件偏好设置' }),
    ).toHaveAttribute('href', '/settings/email');
  });
});
