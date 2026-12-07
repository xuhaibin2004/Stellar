import { describe, expect, it, vi } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route, Routes } from 'react-router-dom';
import { server } from '@/test/msw/server';
import { renderWithProviders } from '@/test/utils';
import { useAuthStore } from '@/stores/authStore';
import { FollowButton } from './FollowButton';
import { BlockUserButton } from './BlockUserButton';
import { UserProfilePage } from '@/pages/user/UserProfilePage';
import { LeaderboardPage } from '@/pages/growth/LeaderboardPage';
import type { UserProfile } from '@/types/user';

function loginAsMe() {
  useAuthStore.getState().setSession({
    accessToken: 'token',
    refreshToken: 'refresh',
    user: {
      id: '1001',
      username: 'me',
      nickname: '我自己',
      avatarUrl: null,
      role: 'USER',
      techTags: [],
    },
  });
}

function makeProfile(overrides: Partial<UserProfile> = {}): UserProfile {
  return {
    id: '2001',
    username: 'bob',
    nickname: 'Bob',
    avatarUrl: null,
    bio: '热爱技术',
    role: 'USER',
    techTags: ['React'],
    postCount: 3,
    answerCount: 5,
    questionCount: 1,
    likeReceivedCount: 10,
    followerCount: 12,
    followingCount: 4,
    followed: false,
    createdAt: '2026-10-01T10:00:00+08:00',
    reputation: 120,
    level: 2,
    levelName: '活跃成员',
    nextLevelReputation: 300,
    blocked: false,
    ...overrides,
  };
}

describe('SocialAndGrowth — 关注、拉黑与排行榜', () => {
  it('FollowButton 支持关注/取关切换并实时同步粉丝数', async () => {
    const user = userEvent.setup();
    loginAsMe();

    let followed = false;
    let followerCount = 12;

    server.use(
      http.get('*/api/users/:id', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: makeProfile({ followed, followerCount }),
        }),
      ),
      http.get('*/api/posts', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: { list: [], total: 0, page: 1, pageSize: 10 },
        }),
      ),
      http.post('*/api/users/:id/follow', () => {
        followed = true;
        followerCount = 13;
        return HttpResponse.json({
          code: 0,
          message: 'ok',
          data: { followed: true, followerCount: 13 },
        });
      }),
      http.delete('*/api/users/:id/follow', () => {
        followed = false;
        followerCount = 12;
        return HttpResponse.json({
          code: 0,
          message: 'ok',
          data: { followed: false, followerCount: 12 },
        });
      }),
    );

    renderWithProviders(
      <Routes>
        <Route path="/users/:id" element={<UserProfilePage />} />
      </Routes>,
      { initialEntries: ['/users/2001'] },
    );

    await waitFor(() => {
      expect(screen.getByText('Bob')).toBeInTheDocument();
    });
    expect(screen.getByText('12')).toBeInTheDocument();

    const followBtn = screen.getByRole('button', { name: '关注' });
    await user.click(followBtn);

    await waitFor(() => {
      expect(screen.getByRole('button', { name: '已关注' })).toBeInTheDocument();
    });
    expect(screen.getByText('13')).toBeInTheDocument();

    // 移开后再悬停，切换为取消关注并点击
    const followedBtn = screen.getByRole('button', { name: '已关注' });
    await user.unhover(followedBtn);
    await user.hover(followedBtn);
    const unfollowBtn = await screen.findByRole('button', { name: '取消关注' });
    await user.click(unfollowBtn);

    await waitFor(() => {
      expect(screen.getByRole('button', { name: '关注' })).toBeInTheDocument();
    });
    expect(screen.getByText('12')).toBeInTheDocument();
  });

  it('FollowButton 独立组件点击触发状态回调', async () => {
    const user = userEvent.setup();
    loginAsMe();
    const onSuccess = vi.fn();

    server.use(
      http.post('*/api/users/2001/follow', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: { followed: true, followerCount: 5 },
        }),
      ),
    );

    renderWithProviders(
      <FollowButton userId="2001" followed={false} onSuccess={onSuccess} />,
    );

    await user.click(screen.getByRole('button', { name: '关注' }));

    await waitFor(() => {
      expect(onSuccess).toHaveBeenCalledWith({
        followed: true,
        followerCount: 5,
      });
    });
  });

  it('BlockUserButton 展示二次确认文案并在确认后提交拉黑', async () => {
    const user = userEvent.setup();
    loginAsMe();
    const onSuccess = vi.fn();
    let blockCalled = false;

    server.use(
      http.post('*/api/users/2001/block', () => {
        blockCalled = true;
        return HttpResponse.json({
          code: 0,
          message: 'ok',
          data: { blocked: true },
        });
      }),
    );

    renderWithProviders(
      <BlockUserButton
        userId="2001"
        nickname="Bob"
        blocked={false}
        onSuccess={onSuccess}
      />,
    );

    await user.click(screen.getByRole('button', { name: '拉黑用户' }));

    const dialog = await screen.findByRole('dialog');
    expect(
      within(dialog).getByText(
        /拉黑后将自动双向取消关注，且双方无法互发私信、评论或收到彼此互动通知/,
      ),
    ).toBeInTheDocument();
    expect(blockCalled).toBe(false);

    await user.click(within(dialog).getByRole('button', { name: '确认拉黑' }));

    await waitFor(() => {
      expect(blockCalled).toBe(true);
    });
    expect(onSuccess).toHaveBeenCalledWith({ blocked: true });
  });

  it('LeaderboardPage 4 个维度 Tab 切换正确请求对应 type 参数', async () => {
    const user = userEvent.setup();
    const requestedTypes: string[] = [];

    server.use(
      http.get('*/api/leaderboard', ({ request }) => {
        const type =
          new URL(request.url).searchParams.get('type') ?? 'reputation';
        requestedTypes.push(type);
        return HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            type,
            items: [
              {
                rank: 1,
                userId: '2001',
                nickname: `Top-${type}`,
                avatarUrl: null,
                role: 'USER',
                level: 4,
                levelName: '资深成员',
                value: 99,
              },
            ],
          },
        });
      }),
    );

    renderWithProviders(<LeaderboardPage />);

    await waitFor(() => {
      expect(screen.getByText('Top-reputation')).toBeInTheDocument();
    });

    await user.click(screen.getByRole('button', { name: '发帖榜' }));
    await waitFor(() => {
      expect(screen.getByText('Top-posts')).toBeInTheDocument();
    });

    await user.click(screen.getByRole('button', { name: '回答榜' }));
    await waitFor(() => {
      expect(screen.getByText('Top-answers')).toBeInTheDocument();
    });

    await user.click(screen.getByRole('button', { name: '采纳榜' }));
    await waitFor(() => {
      expect(screen.getByText('Top-accepted')).toBeInTheDocument();
    });

    expect(requestedTypes).toEqual([
      'reputation',
      'posts',
      'answers',
      'accepted',
    ]);
  });
});
