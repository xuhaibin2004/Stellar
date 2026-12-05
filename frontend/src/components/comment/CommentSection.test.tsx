import { describe, expect, it } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { server } from '@/test/msw/server';
import { renderWithProviders } from '@/test/utils';
import { CommentSection } from './CommentSection';
import { useAuthStore } from '@/stores/authStore';
import type { CommentView } from '@/types/content';

/** 构造评论视图。 */
function makeComment(overrides: Partial<CommentView> = {}): CommentView {
  return {
    id: '9001',
    content: '这是一条评论',
    author: {
      id: '2001',
      username: 'commenter',
      nickname: '评论者',
      avatarUrl: null,
      role: 'USER',
    },
    createdAt: '2026-12-05T10:00:00+08:00',
    replyToUser: null,
    replyCount: 0,
    replies: [],
    upvoteCount: 0,
    downvoteCount: 0,
    score: 0,
    myVote: 'NONE',
    ...overrides,
  };
}

/** 写入登录态。 */
function login(userId = '3001') {
  useAuthStore.getState().setSession({
    accessToken: 'token',
    refreshToken: 'refresh',
    user: {
      id: userId,
      username: 'me',
      nickname: '我',
      avatarUrl: null,
      role: 'USER',
      techTags: [],
    },
  });
}

/** 评论列表响应。 */
function listResponse(list: CommentView[], total = list.length) {
  return HttpResponse.json({
    code: 0,
    message: 'ok',
    data: { list, total, page: 1, pageSize: 10 },
  });
}

describe('CommentSection — 三端复用通用组件', () => {
  it('正常渲染一级评论与楼中楼回复，并展示「回复 @昵称」', async () => {
    const reply = makeComment({
      id: '9002',
      content: '这是一条楼中楼回复',
      replyToUser: { id: '2001', nickname: '评论者' },
    });

    server.use(
      http.get('*/api/posts/:id/comments', () =>
        listResponse([
          makeComment({ replyCount: 1, replies: [reply] }),
        ]),
      ),
    );

    renderWithProviders(<CommentSection targetType="post" targetId="100" />);

    await waitFor(() => {
      expect(screen.getByText('这是一条评论')).toBeInTheDocument();
    });
    expect(screen.getByText('这是一条楼中楼回复')).toBeInTheDocument();
    // 「回复 @昵称」
    expect(screen.getByText('@评论者')).toBeInTheDocument();
  });

  it('replyCount 大于已加载回复数时展示「展开更多回复」并按页加载 /replies', async () => {
    const user = userEvent.setup();
    let repliesCalled = false;

    server.use(
      http.get('*/api/posts/:id/comments', () =>
        listResponse([
          makeComment({
            replyCount: 15,
            replies: [makeComment({ id: '9002', content: '已预加载的回复' })],
          }),
        ]),
      ),
      http.get('*/api/comments/:rootId/replies', () => {
        repliesCalled = true;
        return listResponse([
          makeComment({ id: '9003', content: '新加载的回复' }),
        ]);
      }),
    );

    renderWithProviders(<CommentSection targetType="post" targetId="100" />);

    await waitFor(() => {
      expect(screen.getByText('已预加载的回复')).toBeInTheDocument();
    });

    const moreButton = screen.getByRole('button', {
      name: /展开更多回复（共 15 条）/,
    });
    await user.click(moreButton);

    await waitFor(() => {
      expect(screen.getByText('新加载的回复')).toBeInTheDocument();
    });
    expect(repliesCalled).toBe(true);
  });

  it('切换排序时重新请求并携带正确 sort 参数', async () => {
    const user = userEvent.setup();
    const seenSorts: string[] = [];

    server.use(
      http.get('*/api/posts/:id/comments', ({ request }) => {
        const sort = new URL(request.url).searchParams.get('sort') ?? '';
        seenSorts.push(sort);
        return listResponse([makeComment()]);
      }),
    );

    renderWithProviders(<CommentSection targetType="post" targetId="100" />);

    await waitFor(() => {
      expect(screen.getByText('这是一条评论')).toBeInTheDocument();
    });
    expect(seenSorts).toContain('oldest');

    await user.click(screen.getByRole('button', { name: '最热' }));
    await waitFor(() => {
      expect(seenSorts).toContain('score');
    });

    await user.click(screen.getByRole('button', { name: '最新' }));
    await waitFor(() => {
      expect(seenSorts).toContain('newest');
    });
  });

  it('提交一级评论不传 parentId，回复楼中楼时传正确 parentId', async () => {
    const user = userEvent.setup();
    login();

    const bodies: Array<{ content: string; parentId?: string | null }> = [];

    server.use(
      http.get('*/api/posts/:id/comments', () =>
        listResponse([makeComment()]),
      ),
      http.post('*/api/posts/:id/comments', async ({ request }) => {
        const body = (await request.json()) as {
          content: string;
          parentId?: string | null;
        };
        bodies.push(body);
        return HttpResponse.json({
          code: 0,
          message: 'ok',
          data: makeComment({ id: '9999', content: body.content }),
        });
      }),
    );

    renderWithProviders(<CommentSection targetType="post" targetId="100" />);

    await waitFor(() => {
      expect(screen.getByText('这是一条评论')).toBeInTheDocument();
    });

    // 一级评论
    await user.type(screen.getByPlaceholderText('写下你的评论…'), '顶层评论');
    await user.click(screen.getByRole('button', { name: '发送' }));

    await waitFor(() => {
      expect(bodies).toHaveLength(1);
    });
    expect(bodies[0].content).toBe('顶层评论');
    expect(bodies[0].parentId).toBeNull();

    // 楼中楼回复：parentId 必须是被回复评论的 id
    await user.click(screen.getByRole('button', { name: '回复' }));
    const replyBox = await screen.findByPlaceholderText('回复 @评论者…');
    await user.type(replyBox, '楼中楼回复');

    // 回复框内的发送按钮（此时页面上有主输入框 + 回复输入框两个）
    const sendButtons = screen.getAllByRole('button', { name: '发送' });
    await user.click(sendButtons[sendButtons.length - 1]);

    await waitFor(() => {
      expect(bodies).toHaveLength(2);
    });
    expect(bodies[1].content).toBe('楼中楼回复');
    expect(bodies[1].parentId).toBe('9001');
  });

  it('投票状态切换：点击 UP 发 upvote，再次点击同一方向发 unupvote', async () => {
    const user = userEvent.setup();
    login();

    const calls: string[] = [];
    // 让 mock 反映投票状态变化，UI 才能从返回值更新
    let myVote: 'NONE' | 'UP' = 'NONE';

    server.use(
      http.get('*/api/posts/:id/comments', () =>
        listResponse([
          makeComment({
            myVote,
            upvoteCount: myVote === 'UP' ? 1 : 0,
            score: myVote === 'UP' ? 1 : 0,
          }),
        ]),
      ),
      http.post('*/api/comments/:id/upvote', () => {
        calls.push('upvote');
        myVote = 'UP';
        return HttpResponse.json({
          code: 0,
          message: 'ok',
          data: { myVote: 'UP', upvoteCount: 1, downvoteCount: 0, score: 1 },
        });
      }),
      http.delete('*/api/comments/:id/upvote', () => {
        calls.push('unupvote');
        myVote = 'NONE';
        return HttpResponse.json({
          code: 0,
          message: 'ok',
          data: { myVote: 'NONE', upvoteCount: 0, downvoteCount: 0, score: 0 },
        });
      }),
    );

    renderWithProviders(<CommentSection targetType="post" targetId="100" />);

    await waitFor(() => {
      expect(screen.getByText('这是一条评论')).toBeInTheDocument();
    });

    const upvoteButton = screen.getByRole('button', { name: /赞同/ });
    expect(upvoteButton).toHaveAttribute('aria-pressed', 'false');

    await user.click(upvoteButton);
    await waitFor(() => {
      expect(calls).toContain('upvote');
    });

    // 点赞后列表重新拉取，myVote 变为 UP
    await waitFor(() => {
      expect(screen.getByRole('button', { name: /赞同/ })).toHaveAttribute(
        'aria-pressed',
        'true',
      );
    });

    // 再次点击同一方向 → 取消投票
    await user.click(screen.getByRole('button', { name: /赞同/ }));
    await waitFor(() => {
      expect(calls).toContain('unupvote');
    });
  });

  it('locked=true 时禁用回复并给出锁定提示', async () => {
    login();

    server.use(
      http.get('*/api/questions/:id/comments', () =>
        listResponse([makeComment()]),
      ),
    );

    renderWithProviders(
      <CommentSection targetType="question" targetId="100" locked />,
    );

    await waitFor(() => {
      expect(screen.getByText('这是一条评论')).toBeInTheDocument();
    });

    // 锁定提示
    expect(
      screen.getByText('该内容已被锁定，暂不允许新增评论'),
    ).toBeInTheDocument();

    // 不应有主输入框
    expect(screen.queryByPlaceholderText('写下你的评论…')).toBeNull();
    // 不应有回复按钮
    expect(screen.queryByRole('button', { name: '回复' })).toBeNull();
  });

  it('三端适配器路径正确：question / answer 使用各自资源前缀', async () => {
    const requestedPaths: string[] = [];

    server.use(
      http.get('*/api/questions/:id/comments', ({ request }) => {
        requestedPaths.push(new URL(request.url).pathname);
        return listResponse([makeComment()]);
      }),
      http.get('*/api/answers/:id/comments', ({ request }) => {
        requestedPaths.push(new URL(request.url).pathname);
        return listResponse([makeComment()]);
      }),
    );

    const { unmount } = renderWithProviders(
      <CommentSection targetType="question" targetId="555" />,
    );
    await waitFor(() => {
      expect(screen.getByText('这是一条评论')).toBeInTheDocument();
    });
    unmount();

    renderWithProviders(<CommentSection targetType="answer" targetId="777" />);
    await waitFor(() => {
      expect(screen.getByText('这是一条评论')).toBeInTheDocument();
    });

    expect(requestedPaths).toContain('/api/questions/555/comments');
    expect(requestedPaths).toContain('/api/answers/777/comments');
  });

  it('删除评论需二次确认，确认后调用 DELETE', async () => {
    const user = userEvent.setup();
    // 登录用户即评论作者
    login('2001');

    let deleted = false;

    server.use(
      http.get('*/api/posts/:id/comments', () =>
        listResponse([makeComment()]),
      ),
      http.delete('*/api/comments/:id', () => {
        deleted = true;
        return new HttpResponse(null, { status: 204 });
      }),
    );

    renderWithProviders(<CommentSection targetType="post" targetId="100" />);

    await waitFor(() => {
      expect(screen.getByText('这是一条评论')).toBeInTheDocument();
    });

    await user.click(screen.getByRole('button', { name: '删除' }));

    // 弹出二次确认
    const dialog = await screen.findByRole('dialog');
    expect(within(dialog).getByText('删除评论')).toBeInTheDocument();
    expect(deleted).toBe(false);

    await user.click(within(dialog).getByRole('button', { name: '删除' }));

    await waitFor(() => {
      expect(deleted).toBe(true);
    });
  });

  it('未登录时不展示评论输入框，提示登录', async () => {
    server.use(
      http.get('*/api/posts/:id/comments', () => listResponse([makeComment()])),
    );

    renderWithProviders(<CommentSection targetType="post" targetId="100" />);

    await waitFor(() => {
      expect(screen.getByText('这是一条评论')).toBeInTheDocument();
    });

    expect(screen.queryByPlaceholderText('写下你的评论…')).toBeNull();
    expect(screen.getByText('登录')).toBeInTheDocument();
  });

  it('评论内容用文本插值渲染，不执行 HTML（防 XSS）', async () => {
    const xss = '<img src=x onerror="alert(1)">恶意内容';

    server.use(
      http.get('*/api/posts/:id/comments', () =>
        listResponse([makeComment({ content: xss })]),
      ),
    );

    const { container } = renderWithProviders(
      <CommentSection targetType="post" targetId="100" />,
    );

    await waitFor(() => {
      expect(screen.getByText(xss)).toBeInTheDocument();
    });

    // 恶意标签不应被解析为真实 DOM 元素
    expect(container.querySelector('img[src="x"]')).toBeNull();
  });
});
