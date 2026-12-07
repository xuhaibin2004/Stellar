import { describe, expect, it } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { server } from '@/test/msw/server';
import { renderWithProviders } from '@/test/utils';
import { useAuthStore } from '@/stores/authStore';
import { AdminReviewsPage } from './AdminReviewsPage';
import { AdminReportsPage } from './AdminReportsPage';

function loginModerator() {
  useAuthStore.getState().setSession({
    accessToken: 'mod-token',
    refreshToken: 'mod-refresh',
    user: {
      id: '2',
      username: 'mod',
      nickname: '版主小新',
      avatarUrl: null,
      role: 'MODERATOR',
      techTags: [],
    },
  });
}

describe('审核队列与举报工单中心', () => {
  it('审核驳回未填 note 前端拦阻；批量审核混合结果正确渲染 <BatchResultModal />', async () => {
    loginModerator();
    const user = userEvent.setup();
    let rejectNoteSent: string | undefined;

    server.use(
      http.get('*/api/admin/reviews/counts', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: { post: 2, question: 0, answer: 0, total: 2 },
        }),
      ),
      http.get('*/api/admin/reviews/posts', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            list: [
              {
                targetType: 'POST',
                targetId: '101',
                title: '待审帖子一',
                excerpt: '摘要内容一',
                author: {
                  id: '301',
                  nickname: '用户甲',
                  avatarUrl: null,
                  role: 'USER',
                },
                createdAt: '2026-12-07T09:00:00+08:00',
              },
              {
                targetType: 'POST',
                targetId: '102',
                title: '待审帖子二',
                excerpt: '摘要内容二',
                author: {
                  id: '302',
                  nickname: '用户乙',
                  avatarUrl: null,
                  role: 'USER',
                },
                createdAt: '2026-12-07T09:05:00+08:00',
              },
            ],
            total: 2,
            page: 1,
            pageSize: 10,
          },
        }),
      ),
      http.post('*/api/admin/reviews/posts/101/reject', async ({ request }) => {
        const body = (await request.json()) as { note?: string };
        rejectNoteSent = body.note;
        return HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            targetType: 'POST',
            targetId: '101',
            status: 'REJECTED',
            isPinned: false,
            isFeatured: false,
            isLocked: false,
          },
        });
      }),
      http.post('*/api/admin/reviews/batch', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            total: 3,
            succeeded: 1,
            converged: 1,
            failed: 1,
            items: [
              {
                targetType: 'POST',
                targetId: '101',
                success: true,
                outcome: 'RESOLVED',
                errorCode: null,
                message: null,
                convergedByReportId: null,
              },
              {
                targetType: 'POST',
                targetId: '102',
                success: true,
                outcome: 'CONVERGED',
                errorCode: null,
                message: null,
                convergedByReportId: '9001',
              },
              {
                targetType: 'POST',
                targetId: '103',
                success: false,
                outcome: 'CONFLICT',
                errorCode: 20005,
                message: '已被他人并发处理',
                convergedByReportId: null,
              },
            ],
          },
        }),
      ),
    );

    renderWithProviders(<AdminReviewsPage />);

    await waitFor(() => {
      expect(screen.getByText('待审帖子一')).toBeInTheDocument();
    });

    // 单条驳回不填原因应前端拦截
    const rejectButtons = screen.getAllByRole('button', { name: '驳回' });
    await user.click(rejectButtons[0]);
    await user.click(screen.getByRole('button', { name: '确认驳回' }));
    expect(screen.getByText('驳回原因不能为空（1-255 字符）')).toBeInTheDocument();
    expect(rejectNoteSent).toBeUndefined();

    // 填写原因后正常提交
    await user.type(
      screen.getByPlaceholderText('请说明具体违规或需修改的点…'),
      '包含引战内容',
    );
    await user.click(screen.getByRole('button', { name: '确认驳回' }));
    await waitFor(() => {
      expect(rejectNoteSent).toBe('包含引战内容');
    });

    // 多选并批量通过 -> 检验 BatchResultModal 混合项展示
    await user.click(screen.getByLabelText('选择审核项 101'));
    await user.click(screen.getByLabelText('选择审核项 102'));
    await user.click(screen.getByRole('button', { name: '批量通过' }));
    await user.click(screen.getByRole('button', { name: '确认通过' }));

    await waitFor(() => {
      expect(screen.getByText('批量审核结果')).toBeInTheDocument();
    });
    expect(screen.getByText('已由关联工单 #9001 自动收敛')).toBeInTheDocument();
    expect(screen.getByText('[20005] 已被他人并发处理')).toBeInTheDocument();
  });

  it('/admin/reports 受理举报并联动 HIDE + convergeSameTarget 正确发包，且支持删除违规私信', async () => {
    loginModerator();
    const user = userEvent.setup();
    let resolveBody: unknown = null;
    let deletedMsgId: string | null = null;

    const postReport = {
      id: '8001',
      targetType: 'POST',
      targetId: '401',
      contextId: null,
      targetTitle: '违规广告帖子',
      targetAuthor: {
        id: '301',
        nickname: '发帖人',
        avatarUrl: null,
        role: 'USER',
      },
      reporter: { id: '302', nickname: '举报人', avatarUrl: null },
      reason: 'ADVERTISEMENT',
      description: '推广灰色链接',
      status: 'PENDING',
      handledBy: null,
      handledAt: null,
      handleNote: null,
      createdAt: '2026-12-07T08:00:00+08:00',
    };

    const msgReport = {
      ...postReport,
      id: '8002',
      targetType: 'MESSAGE',
      targetId: '777',
      targetTitle: '私信违规广告原文',
    };

    server.use(
      http.get('*/api/admin/reports', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            list: [postReport, msgReport],
            total: 2,
            page: 1,
            pageSize: 10,
          },
        }),
      ),
      http.get('*/api/admin/reports/8001', () =>
        HttpResponse.json({ code: 0, message: 'ok', data: postReport }),
      ),
      http.get('*/api/admin/reports/8002', () =>
        HttpResponse.json({ code: 0, message: 'ok', data: msgReport }),
      ),
      http.post('*/api/admin/reports/8001/resolve', async ({ request }) => {
        resolveBody = await request.json();
        return HttpResponse.json({
          code: 0,
          message: 'ok',
          data: { ...postReport, status: 'ACCEPTED' },
        });
      }),
      http.delete('*/api/admin/messages/777', () => {
        deletedMsgId = '777';
        return new HttpResponse(null, { status: 204 });
      }),
    );

    renderWithProviders(<AdminReportsPage />);

    await waitFor(() => {
      expect(screen.getByText('违规广告帖子')).toBeInTheDocument();
    });

    const detailButtons = screen.getAllByRole('button', { name: '详情 / 处理' });
    await user.click(detailButtons[0]);

    await waitFor(() => {
      expect(screen.getByLabelText('同时处置目标内容')).toBeInTheDocument();
    });

    await user.selectOptions(screen.getByLabelText('同时处置目标内容'), 'HIDE');
    await user.type(
      screen.getByPlaceholderText('填写处置说明…'),
      '确认违规，隐藏并收敛',
    );
    await user.click(screen.getByRole('button', { name: '提交处理决定' }));

    await waitFor(() => {
      expect(resolveBody).toEqual({
        result: 'ACCEPTED',
        note: '确认违规，隐藏并收敛',
        convergeSameTarget: true,
        targetAction: 'HIDE',
      });
    });

    // 关闭后切入私信举报删除私信
    await user.click(screen.getByRole('button', { name: '关闭详情' }));
    await user.click(detailButtons[1]);

    await waitFor(() => {
      expect(
        screen.getByRole('button', { name: '删除该违规私信' }),
      ).toBeInTheDocument();
    });
    await user.click(screen.getByRole('button', { name: '删除该违规私信' }));
    await user.click(screen.getByRole('button', { name: '确认删除' }));

    await waitFor(() => {
      expect(deletedMsgId).toBe('777');
    });
  });
});
