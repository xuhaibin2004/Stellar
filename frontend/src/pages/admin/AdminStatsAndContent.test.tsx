import { describe, expect, it } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { server } from '@/test/msw/server';
import { renderWithProviders } from '@/test/utils';
import { useAuthStore } from '@/stores/authStore';
import { AdminStatisticsPage } from './AdminStatisticsPage';
import { AdminContentPage } from './AdminContentPage';

function loginAdmin() {
  useAuthStore.getState().setSession({
    accessToken: 'admin-token',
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

describe('数据统计看板与后台内容管理', () => {
  it('/admin/statistics 完整渲染 7 维数据、处理 null 比率并响应天数切换', async () => {
    loginAdmin();
    const user = userEvent.setup();
    const requestedDays: number[] = [];

    server.use(
      http.get('*/api/admin/statistics/overview', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            users: 120,
            posts: 45,
            questions: 30,
            answers: 68,
            comments: 210,
            pendingReports: 4,
            pendingReviews: 2,
            bannedUsers: 3,
            mutedUsers: 5,
          },
        }),
      ),
      http.get('*/api/admin/statistics/trend', ({ request }) => {
        const url = new URL(request.url);
        requestedDays.push(Number(url.searchParams.get('days') ?? 30));
        return HttpResponse.json({
          code: 0,
          message: 'ok',
          data: [
            {
              date: '2026-12-06',
              newUsers: 2,
              posts: 3,
              questions: 1,
              answers: 4,
              comments: 9,
              visitors: 30,
              activeUsers: 18,
              votes: 12,
              emailsSent: 6,
            },
            {
              date: '2026-12-07',
              newUsers: 4,
              posts: 5,
              questions: 2,
              answers: 6,
              comments: 11,
              visitors: 42,
              activeUsers: 25,
              votes: 15,
              emailsSent: 8,
            },
          ],
        });
      }),
      http.get('*/api/admin/statistics/qa', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            total: 30,
            answered: 24,
            solved: 18,
            answerTotal: 68,
            answerRate: 80.0,
            solvedRate: 60.0,
            avgAnswersPerQuestion: 2.3,
            avgFirstAnswerMinutes: null,
          },
        }),
      ),
      http.get('*/api/admin/statistics/moderation', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            reportsTotal: 25,
            pending: 4,
            accepted: 15,
            rejected: 6,
            actionsLast7d: 19,
            activeBans: 3,
            activeMutes: 5,
          },
        }),
      ),
      http.get('*/api/admin/statistics/mail', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            byStatus: {
              pending: 1,
              sending: 0,
              sent: 50,
              failed: 2,
              skipped: 3,
            },
            sentLast7d: 20,
            failedLast7d: 1,
            skippedLast7d: 2,
            successRate: 95.2,
            hardBounces: 1,
            suppressions: 2,
            avgAttemptsSent: null,
            byCategory: {
              COMMENT: 15,
              MENTION: 5,
              QA: 10,
              FOLLOW: 8,
              DIGEST: 4,
              SECURITY: 12,
              TEST: 2,
            },
          },
        }),
      ),
      http.get('*/api/admin/statistics/account', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            usersTotal: 120,
            usersDeleted: 3,
            pendingDeletions: 1,
            exportsTotal: 8,
            exportsByStatus: {
              pending: 0,
              running: 0,
              completed: 7,
              failed: 1,
            },
            exportsLast7d: 3,
            twoFactorEnabled: 40,
            emailVerified: 96,
            emailVerifiedRate: 80.0,
          },
        }),
      ),
      http.get('*/api/admin/statistics/engagement', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            answerVotes: 100,
            questionCommentVotes: 20,
            postCommentVotes: 40,
            answerCommentVotes: 15,
            votesTotal: 175,
            votesLast7d: 33,
            likes: 88,
            likesLast7d: 14,
            favorites: 52,
            favoritesLast7d: 9,
          },
        }),
      ),
    );

    renderWithProviders(<AdminStatisticsPage />);

    await waitFor(() => {
      expect(screen.getByText('数据统计看板')).toBeInTheDocument();
      expect(screen.getByText('问答质量')).toBeInTheDocument();
    });

    // 验证 null 字段优雅渲染 --
    expect(screen.getAllByText('--').length).toBeGreaterThanOrEqual(2);
    expect(screen.getByRole('img', { name: '按日趋势折线图' })).toBeInTheDocument();

    // 验证 mutedUsers 快捷链接不带非法 status=MUTED
    const mutedLink = screen.getByText('禁言中账号').closest('a');
    expect(mutedLink).toHaveAttribute(
      'href',
      '/admin/users?status=ACTIVE&notice=muted',
    );

    await user.click(screen.getByRole('button', { name: '7 天' }));
    await waitFor(() => {
      expect(requestedDays).toContain(7);
    });
  });

  it('/admin/content 支持帖子单条置顶（Query reason）与批量处置结果展示', async () => {
    loginAdmin();
    const user = userEvent.setup();
    let pinReasonQuery: string | null = null;
    let batchRequestBody: unknown = null;

    server.use(
      http.get('*/api/admin/content/posts', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            list: [
              {
                id: '501',
                title: '待置顶帖子',
                summary: '摘要',
                status: 'PUBLISHED',
                board: { id: '10', slug: 'tech', name: '技术' },
                tags: [],
                author: {
                  id: '201',
                  username: 'u201',
                  nickname: '作者A',
                  avatarUrl: null,
                  role: 'USER',
                },
                viewCount: 10,
                likeCount: 2,
                commentCount: 1,
                favoriteCount: 0,
                isPinned: false,
                isFeatured: false,
                publishedAt: '2026-12-06T10:00:00+08:00',
                createdAt: '2026-12-06T09:00:00+08:00',
                isLocked: false,
              },
            ],
            total: 1,
            page: 1,
            pageSize: 10,
          },
        }),
      ),
      http.post('*/api/admin/posts/501/pin', ({ request }) => {
        pinReasonQuery = new URL(request.url).searchParams.get('reason');
        return HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            targetType: 'POST',
            targetId: '501',
            status: 'PUBLISHED',
            isPinned: true,
            isFeatured: false,
            isLocked: false,
          },
        });
      }),
      http.post('*/api/admin/content/batch', async ({ request }) => {
        batchRequestBody = await request.json();
        return HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            total: 1,
            succeeded: 1,
            converged: 0,
            failed: 0,
            items: [
              {
                targetType: 'POST',
                targetId: '501',
                success: true,
                outcome: 'RESOLVED',
                errorCode: null,
                message: null,
                convergedByReportId: null,
              },
            ],
          },
        });
      }),
    );

    renderWithProviders(<AdminContentPage />);

    await waitFor(() => {
      expect(screen.getByText('待置顶帖子')).toBeInTheDocument();
    });

    // 单条置顶并填原因，校验 query ?reason=...
    await user.click(screen.getByRole('button', { name: '置顶' }));
    await user.type(
      screen.getByPlaceholderText('请输入处置原因，将记入治理审计日志'),
      '优质精华',
    );
    await user.click(screen.getByRole('button', { name: '确认置顶' }));

    await waitFor(() => {
      expect(pinReasonQuery).toBe('优质精华');
    });

    // 勾选批量处置
    await user.click(screen.getByLabelText('选择内容 501'));
    await user.click(screen.getByRole('button', { name: '执行批量处置' }));

    await waitFor(() => {
      expect(batchRequestBody).toEqual({
        action: 'HIDE',
        items: [{ targetType: 'POST', targetId: '501' }],
        convergePendingReports: true,
      });
      expect(screen.getByText('批量内容处置结果')).toBeInTheDocument();
    });
  });
});
