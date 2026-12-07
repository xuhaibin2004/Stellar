import { describe, expect, it, vi } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { server } from '@/test/msw/server';
import { renderWithProviders } from '@/test/utils';
import { useAuthStore } from '@/stores/authStore';
import { ErrorCode } from '@/types/api';
import { ReportModal } from '@/components/report/ReportModal';
import { BanAppealPage } from './BanAppealPage';
import { MyAppealsPage } from './MyAppealsPage';

describe('内容举报与用户申诉闭环', () => {
  it('<ReportModal /> 提交举报并正确处理 409/20006 重复举报提示', async () => {
    const user = userEvent.setup();
    const onClose = vi.fn();

    let call = 0;
    server.use(
      http.post('*/api/reports', () => {
        call += 1;
        if (call === 1) {
          return HttpResponse.json(
            {
              code: ErrorCode.DUPLICATE_REPORT,
              message: '请勿重复举报',
              data: null,
            },
            { status: 409 },
          );
        }
        return HttpResponse.json(
          {
            code: 0,
            message: 'ok',
            data: {
              id: '7001',
              status: 'PENDING',
              createdAt: '2026-12-07T10:00:00+08:00',
            },
          },
          { status: 201 },
        );
      }),
    );

    renderWithProviders(
      <ReportModal
        open
        targetType="POST"
        targetId="301"
        targetLabel="示例帖子标题"
        onClose={onClose}
      />,
    );

    await user.click(screen.getByRole('button', { name: '提交举报' }));

    await waitFor(() => {
      expect(
        screen.getByText('你已举报过该内容，请等待管理员处理'),
      ).toBeInTheDocument();
    });
    expect(onClose).not.toHaveBeenCalled();

    await user.click(screen.getByRole('button', { name: '提交举报' }));
    await waitFor(() => {
      expect(onClose).toHaveBeenCalledTimes(1);
    });
  });

  it('/appeals/ban 支持免登录提交封禁申诉并查询申诉进度', async () => {
    const user = userEvent.setup();

    server.use(
      http.post('*/api/appeals/ban', () =>
        HttpResponse.json(
          {
            code: 0,
            message: 'ok',
            data: {
              id: '8001',
              status: 'PENDING',
              createdAt: '2026-12-07T11:00:00+08:00',
            },
          },
          { status: 201 },
        ),
      ),
      http.post('*/api/appeals/ban/status', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: [
            {
              id: '8001',
              appealType: 'USER_BAN',
              targetType: 'USER',
              targetId: '1001',
              contextId: null,
              targetTitle: '疑似误封',
              reason: '账号近期无任何违规发言，请求核查解封',
              evidenceUrls: ['/uploads/2026/12/proof.png'],
              status: 'PENDING',
              handleNote: null,
              restorationStatus: 'NONE',
              handledAt: null,
              createdAt: '2026-12-07T11:00:00+08:00',
            },
          ],
        }),
      ),
    );

    renderWithProviders(<BanAppealPage />);

    await user.type(screen.getByLabelText('账号'), 'banned_user');
    await user.type(screen.getByLabelText('密码'), 'pass1234');
    await user.type(
      screen.getByLabelText(/申诉理由/),
      '账号近期无任何违规发言，请求核查解封',
    );
    await user.type(
      screen.getByLabelText(/举证路径/),
      '/uploads/2026/12/proof.png',
    );
    await user.click(screen.getByRole('button', { name: '添加' }));
    await user.click(screen.getByRole('button', { name: '提交封禁申诉' }));

    await waitFor(() => {
      expect(screen.getByText(/申诉提交成功（工单号 #8001）/)).toBeInTheDocument();
    });

    // 切换到查询进度（复用同一凭证状态）
    await user.click(screen.getByRole('button', { name: /立即查询申诉进度/ }));

    await waitFor(() => {
      expect(screen.getByText('封禁申诉 #8001')).toBeInTheDocument();
    });
    expect(
      screen.getByText(/账号近期无任何违规发言，请求核查解封/),
    ).toBeInTheDocument();
  });

  it('/appeals/mine 仅对 PENDING 状态展示撤回按钮，撤回后状态更新为 WITHDRAWN', async () => {
    const user = userEvent.setup();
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

    let withdrawn = false;

    server.use(
      http.get('*/api/appeals/mine', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            list: [
              {
                id: '9101',
                appealType: 'CONTENT_REJECT',
                targetType: 'POST',
                targetId: '401',
                contextId: null,
                targetTitle: '被驳回的帖子',
                reason: '文章仅包含技术笔记，无推广成分',
                evidenceUrls: null,
                status: withdrawn ? 'WITHDRAWN' : 'PENDING',
                handleNote: null,
                restorationStatus: 'NONE',
                handledAt: null,
                createdAt: '2026-12-07T09:00:00+08:00',
              },
              {
                id: '9102',
                appealType: 'USER_MUTE',
                targetType: 'USER',
                targetId: '1001',
                contextId: null,
                targetTitle: '禁言申诉',
                reason: '属于技术讨论上下文被误判',
                evidenceUrls: null,
                status: 'REJECTED',
                handleNote: '经核实确属违规',
                restorationStatus: 'NONE',
                handledAt: '2026-12-07T09:30:00+08:00',
                createdAt: '2026-12-07T08:00:00+08:00',
              },
            ],
            total: 2,
            page: 1,
            pageSize: 10,
          },
        }),
      ),
      http.post('*/api/appeals/9101/withdraw', () => {
        withdrawn = true;
        return HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            id: '9101',
            appealType: 'CONTENT_REJECT',
            targetType: 'POST',
            targetId: '401',
            contextId: null,
            targetTitle: '被驳回的帖子',
            reason: '文章仅包含技术笔记，无推广成分',
            evidenceUrls: null,
            status: 'WITHDRAWN',
            handleNote: null,
            restorationStatus: 'NONE',
            handledAt: '2026-12-07T11:30:00+08:00',
            createdAt: '2026-12-07T09:00:00+08:00',
          },
        });
      }),
    );

    renderWithProviders(<MyAppealsPage />);

    await waitFor(() => {
      expect(screen.getByText('被驳回的帖子')).toBeInTheDocument();
    });

    // 只有 PENDING 工单有撤回按钮
    expect(screen.getAllByRole('button', { name: '撤回申诉' })).toHaveLength(1);

    await user.click(screen.getByRole('button', { name: '撤回申诉' }));
    await user.click(screen.getByRole('button', { name: '确认撤回' }));

    await waitFor(() => {
      expect(
        screen.queryByRole('button', { name: '撤回申诉' }),
      ).not.toBeInTheDocument();
    });
    expect(screen.getByTestId('appeal-item-9101')).toHaveTextContent('已撤回');
  });
});
