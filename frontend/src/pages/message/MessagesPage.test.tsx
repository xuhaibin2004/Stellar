import { afterEach, describe, expect, it } from 'vitest';
import { http, HttpResponse } from 'msw';
import { act, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { QueryClientProvider } from '@tanstack/react-query';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { server } from '@/test/msw/server';
import { createTestQueryClient } from '@/test/utils';
import { useAuthStore } from '@/stores/authStore';
import { useRealtimeStore } from '@/stores/realtimeStore';
import { applyMessageRecalledToCache } from '@/realtime/useRealtimeStream';
import type { ConversationItem, MessageView } from '@/types/message';
import { MessagesPage } from './MessagesPage';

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

function makeConversation(
  overrides: Partial<ConversationItem> = {},
): ConversationItem {
  return {
    id: 'conv-1',
    peer: {
      id: '2001',
      username: 'alice',
      nickname: 'Alice',
      avatarUrl: null,
      role: 'USER',
    },
    lastMessagePreview: '最新一条消息',
    lastMessageAt: '2026-12-06T23:40:00+08:00',
    unreadCount: 0,
    createdAt: '2026-12-06T20:00:00+08:00',
    lastMessageStatus: 'NORMAL',
    lastMessageSenderId: '2001',
    ...overrides,
  };
}

function makeMessage(overrides: Partial<MessageView> = {}): MessageView {
  return {
    id: 'm-1',
    conversationId: 'conv-1',
    senderId: '1001',
    receiverId: '2001',
    content: '消息内容',
    isDeleted: false,
    status: 'NORMAL',
    isRecalled: false,
    recalledAt: null,
    createdAt: new Date(Date.now() - 30_000).toISOString(),
    ...overrides,
  };
}

function renderMessages(initialEntry = '/messages/conv-1') {
  const queryClient = createTestQueryClient();
  const utils = render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter initialEntries={[initialEntry]}>
        <Routes>
          <Route path="/messages" element={<MessagesPage />} />
          <Route path="/messages/:conversationId" element={<MessagesPage />} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  );
  return { ...utils, queryClient };
}

describe('MessagesPage — 私信核心流程与撤回/拦截', () => {
  afterEach(() => {
    useRealtimeStore.getState().reset();
  });

  it('支持 beforeId 向上加载历史消息并按时间正序拼接', async () => {
    const user = userEvent.setup();
    loginAsMe();

    const seenBeforeIds: Array<string | null> = [];
    const conv = makeConversation();

    server.use(
      http.get('*/api/conversations', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: { list: [conv], total: 1, page: 1, pageSize: 10 },
        }),
      ),
      http.get('*/api/conversations/:id/messages', ({ request }) => {
        const beforeId = new URL(request.url).searchParams.get('beforeId');
        seenBeforeIds.push(beforeId);

        if (!beforeId) {
          return HttpResponse.json({
            code: 0,
            message: 'ok',
            data: {
              conversation: conv,
              // 后端倒序返回（新→旧）
              messages: [
                makeMessage({ id: 'm-20', content: '较新的消息' }),
                makeMessage({ id: 'm-10', content: '中间的消息' }),
              ],
              hasMore: true,
              nextBeforeId: 'm-10',
            },
          });
        }

        return HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            conversation: conv,
            messages: [makeMessage({ id: 'm-01', content: '更早的历史消息' })],
            hasMore: false,
            nextBeforeId: null,
          },
        });
      }),
    );

    renderMessages();

    await waitFor(() => {
      expect(screen.getByText('较新的消息')).toBeInTheDocument();
    });

    const loadMoreBtn = screen.getByRole('button', {
      name: '加载更多历史消息',
    });
    await user.click(loadMoreBtn);

    await waitFor(() => {
      expect(screen.getByText('更早的历史消息')).toBeInTheDocument();
    });

    expect(seenBeforeIds).toEqual([null, 'm-10']);

    // 校验 DOM 顺序：更早历史消息在较新消息之前
    const items = screen.getAllByTestId(/^message-item-/);
    expect(items.map((el) => el.getAttribute('data-testid'))).toEqual([
      'message-item-m-01',
      'message-item-m-10',
      'message-item-m-20',
    ]);
  });

  it('本人 120 秒内消息显示撤回按钮，超 120 秒隐藏撤回按钮', async () => {
    loginAsMe();
    const conv = makeConversation();

    const recentOwn = makeMessage({
      id: 'm-recent',
      senderId: '1001',
      content: '刚刚发的消息',
      createdAt: new Date(Date.now() - 30_000).toISOString(),
    });
    const expiredOwn = makeMessage({
      id: 'm-expired',
      senderId: '1001',
      content: '两分钟前发的消息',
      createdAt: new Date(Date.now() - 180_000).toISOString(),
    });

    server.use(
      http.get('*/api/conversations', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: { list: [conv], total: 1, page: 1, pageSize: 10 },
        }),
      ),
      http.get('*/api/conversations/:id/messages', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            conversation: conv,
            messages: [recentOwn, expiredOwn],
            hasMore: false,
            nextBeforeId: null,
          },
        }),
      ),
    );

    renderMessages();

    await waitFor(() => {
      expect(screen.getByText('刚刚发的消息')).toBeInTheDocument();
    });

    const recentBubble = screen.getByTestId('message-item-m-recent');
    const expiredBubble = screen.getByTestId('message-item-m-expired');

    expect(
      within(recentBubble).getByRole('button', { name: '撤回' }),
    ).toBeInTheDocument();
    expect(
      within(expiredBubble).queryByRole('button', { name: '撤回' }),
    ).toBeNull();
  });

  it('收到 message_recalled 后原地替换为「该消息已撤回」', async () => {
    loginAsMe();
    const conv = makeConversation();
    const peerMsg = makeMessage({
      id: 'm-peer',
      senderId: '2001',
      receiverId: '1001',
      content: '对方发的原文',
      createdAt: new Date(Date.now() - 10_000).toISOString(),
    });

    server.use(
      http.get('*/api/conversations', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: { list: [conv], total: 1, page: 1, pageSize: 10 },
        }),
      ),
      http.get('*/api/conversations/:id/messages', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            conversation: conv,
            messages: [peerMsg],
            hasMore: false,
            nextBeforeId: null,
          },
        }),
      ),
    );

    const { queryClient } = renderMessages();

    await waitFor(() => {
      expect(screen.getByText('对方发的原文')).toBeInTheDocument();
    });

    act(() => {
      applyMessageRecalledToCache(queryClient, {
        conversationId: 'conv-1',
        messageId: 'm-peer',
        senderId: '2001',
        recalledAt: new Date().toISOString(),
        wasLastMessage: true,
        lastMessagePreview: '该消息已撤回',
        unreadCount: 0,
      });
    });

    await waitFor(() => {
      expect(screen.queryByText('对方发的原文')).toBeNull();
      expect(
        within(screen.getByTestId('message-item-m-peer')).getByText(
          '该消息已撤回',
        ),
      ).toBeInTheDocument();
    });
  });

  it('409/20005 拉黑拦截时保留输入框草稿并展示错误提示', async () => {
    const user = userEvent.setup();
    loginAsMe();
    const conv = makeConversation();

    server.use(
      http.get('*/api/conversations', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: { list: [conv], total: 1, page: 1, pageSize: 10 },
        }),
      ),
      http.get('*/api/conversations/:id/messages', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            conversation: conv,
            messages: [],
            hasMore: false,
            nextBeforeId: null,
          },
        }),
      ),
      http.post('*/api/conversations/:id/messages', () =>
        HttpResponse.json(
          { code: 20005, message: '对方已拒收你的私信', data: null },
          { status: 409 },
        ),
      ),
    );

    renderMessages();

    const textarea = await screen.findByPlaceholderText(
      /输入私信内容（Enter 发送，Shift\+Enter 换行）/,
    );
    await user.type(textarea, '这段草稿不能丢失');
    await user.click(screen.getByRole('button', { name: '发送' }));

    await waitFor(() => {
      expect(screen.getByRole('alert')).toHaveTextContent('对方已拒收你的私信');
    });

    expect(textarea).toHaveValue('这段草稿不能丢失');
  });
});
