import { createElement } from 'react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { http, HttpResponse } from 'msw';
import { render, waitFor } from '@testing-library/react';
import { QueryClientProvider } from '@tanstack/react-query';
import { MemoryRouter } from 'react-router-dom';
import { server } from '@/test/msw/server';
import { createTestQueryClient } from '@/test/utils';
import { useAuthStore } from '@/stores/authStore';
import { useRealtimeStore } from '@/stores/realtimeStore';
import { createSseClient, createSseParser, type SseFrame } from './sseClient';
import { useRealtimeStream } from './useRealtimeStream';

function seedAuth(accessToken = 'expired-token', refreshToken = 'refresh-token') {
  useAuthStore.getState().setSession({
    accessToken,
    refreshToken,
    user: {
      id: '1001',
      username: 'tester',
      nickname: '测试用户',
      avatarUrl: null,
      role: 'USER',
      techTags: [],
    },
  });
}

function StreamHarness() {
  useRealtimeStream();
  return null;
}

describe('realtime/sseClient — SSE 解析、重连与事件分发', () => {
  afterEach(() => {
    useRealtimeStore.getState().reset();
  });

  it('正确解析跨 chunk 拆分的 SSE 帧与 :heartbeat 注释行', () => {
    const frames: SseFrame[] = [];
    const parser = createSseParser((f) => frames.push(f));

    // 跨 chunk 拆分 + :heartbeat 注释 + CRLF 换行
    parser.feed(':heartbeat\r\n\r\nevent: unre');
    parser.feed('ad\r\ndata: {"count":');
    parser.feed('3}\r');
    parser.feed('\n\r\n:heartbeat\n\nevent: message_unread\ndata: {"conversationId":"c1","totalUnreadCount":2}\n\n');
    parser.end();

    expect(frames).toEqual([
      { event: 'unread', data: '{"count":3}' },
      {
        event: 'message_unread',
        data: '{"conversationId":"c1","totalUnreadCount":2}',
      },
    ]);
  });

  it('依次分发 6 类业务事件并准确更新 realtimeStore 与缓存', async () => {
    seedAuth('valid-token');
    const queryClient = createTestQueryClient();

    let popupFetchCount = 0;
    const streamRef: {
      controller: ReadableStreamDefaultController<Uint8Array> | null;
    } = { controller: null };
    const encoder = new TextEncoder();

    const pushFrame = (event: string, data: unknown) => {
      streamRef.controller?.enqueue(
        encoder.encode(`event: ${event}\ndata: ${JSON.stringify(data)}\n\n`),
      );
    };

    server.use(
      http.get('*/api/announcements/pending-popups', () => {
        popupFetchCount += 1;
        return HttpResponse.json({ code: 0, message: 'ok', data: [] });
      }),
      http.get('*/api/notifications/stream', () => {
        const stream = new ReadableStream<Uint8Array>({
          start(controller) {
            streamRef.controller = controller;
          },
        });
        return new HttpResponse(stream, {
          status: 200,
          headers: { 'Content-Type': 'text/event-stream' },
        });
      }),
    );

    render(
      createElement(
        QueryClientProvider,
        { client: queryClient },
        createElement(MemoryRouter, null, createElement(StreamHarness)),
      ),
    );

    // 等待流连接建立
    await waitFor(() => {
      expect(streamRef.controller).not.toBeNull();
    });

    // 触发一次待弹窗查询以观察 announcement_popup 失效刷新
    await queryClient.fetchQuery({
      queryKey: ['announcements-pending-popups'],
      queryFn: async () => {
        const res = await fetch('/api/announcements/pending-popups');
        return res.json();
      },
    });
    const baselinePopupFetches = popupFetchCount;

    // 1. unread
    pushFrame('unread', { count: 4 });
    await waitFor(() => {
      expect(useRealtimeStore.getState().notificationUnread).toBe(4);
    });

    // 2. notification
    pushFrame('notification', {
      unreadCount: 5,
      notification: {
        id: 'n1',
        type: 'LIKE_POST',
        content: 'Alice 赞了你的帖子',
        actor: { id: '2001', nickname: 'Alice', avatarUrl: null },
        postId: '3001',
        commentId: null,
        questionId: null,
        answerId: null,
        answerCommentId: null,
        questionCommentId: null,
        digestId: null,
        isRead: false,
        createdAt: '2026-12-06T20:00:00+08:00',
      },
    });
    await waitFor(() => {
      expect(useRealtimeStore.getState().notificationUnread).toBe(5);
    });

    // 3. message
    pushFrame('message', {
      conversationId: 'conv-1',
      messageId: 'm1',
      senderId: '2001',
      senderNickname: 'Alice',
      preview: '你好！',
      createdAt: '2026-12-06T20:01:00+08:00',
      unreadCount: 2,
    });
    await waitFor(() => {
      expect(useRealtimeStore.getState().messageUnread).toBe(2);
    });

    // 4. message_recalled
    pushFrame('message_recalled', {
      conversationId: 'conv-1',
      messageId: 'm1',
      senderId: '2001',
      recalledAt: '2026-12-06T20:01:30+08:00',
      wasLastMessage: true,
      lastMessagePreview: '该消息已撤回',
      unreadCount: 1,
    });
    await waitFor(() => {
      expect(useRealtimeStore.getState().messageUnread).toBe(1);
    });

    // 5. message_unread
    pushFrame('message_unread', {
      conversationId: 'conv-1',
      totalUnreadCount: 0,
    });
    await waitFor(() => {
      expect(useRealtimeStore.getState().messageUnread).toBe(0);
    });

    // 6. announcement_popup（触发待确认弹窗查询失效）
    const invalidateSpy = vi.spyOn(queryClient, 'invalidateQueries');
    pushFrame('announcement_popup', {
      announcementId: 'ann-9',
      title: '重要维护公告',
      summary: '今晚维护',
      contentMarkdown: '内容',
      level: 'IMPORTANT',
      pinned: true,
      publishedAt: '2026-12-06T20:02:00+08:00',
      popupExpiresAt: null,
    });
    await waitFor(() => {
      expect(invalidateSpy).toHaveBeenCalledWith({
        queryKey: ['announcements-pending-popups'],
      });
    });
    expect(baselinePopupFetches).toBeGreaterThanOrEqual(1);

    streamRef.controller?.close();
  });

  it('收到 disconnect 事件后立即中止且绝不触发重连', async () => {
    seedAuth('valid-token');
    let connectCount = 0;
    const statuses: string[] = [];
    const encoder = new TextEncoder();

    const fetchMock = vi.fn(async () => {
      connectCount += 1;
      const stream = new ReadableStream<Uint8Array>({
        start(controller) {
          controller.enqueue(encoder.encode('event: disconnect\ndata: {}\n\n'));
          controller.close();
        },
      });
      return new Response(stream, {
        status: 200,
        headers: { 'Content-Type': 'text/event-stream' },
      });
    });

    const received: SseFrame[] = [];
    const client = createSseClient({
      getAccessToken: () => useAuthStore.getState().accessToken,
      refreshAccessToken: vi.fn(),
      onEvent: (frame) => received.push(frame),
      onStatusChange: (s) => statuses.push(s),
      fetchFn: fetchMock as unknown as typeof fetch,
      baseDelayMs: 20,
    });

    client.start();

    await waitFor(() => {
      expect(received).toHaveLength(1);
    });
    expect(received[0].event).toBe('disconnect');
    expect(statuses).toContain('disconnected');

    // 等待足够长时间，确认绝不会发起第二次重连
    await new Promise((r) => setTimeout(r, 120));
    expect(connectCount).toBe(1);
  });

  it('建连返回 401 时调用 Single-Flight 刷新并用新 Bearer 重连成功', async () => {
    seedAuth('expired-access-token', 'seed-refresh');

    const seenAuthHeaders: string[] = [];
    let refreshCalls = 0;

    server.use(
      http.post('*/api/auth/refresh', () => {
        refreshCalls += 1;
        return HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            accessToken: 'fresh-access-token',
            refreshToken: 'rotated-refresh-token',
            tokenType: 'Bearer',
            expiresIn: 1800,
            user: {
              id: '1001',
              username: 'tester',
              nickname: '测试用户',
              avatarUrl: null,
              role: 'USER',
              techTags: [],
            },
          },
        });
      }),
      http.get('*/api/notifications/stream', ({ request }) => {
        const auth = request.headers.get('Authorization') ?? '';
        seenAuthHeaders.push(auth);
        if (auth === 'Bearer expired-access-token') {
          return HttpResponse.json(
            { code: 10003, message: 'unauthorized', data: null },
            { status: 401 },
          );
        }
        const encoder = new TextEncoder();
        const stream = new ReadableStream<Uint8Array>({
          start(controller) {
            controller.enqueue(
              encoder.encode('event: unread\ndata: {"count":7}\n\n'),
            );
          },
        });
        return new HttpResponse(stream, {
          status: 200,
          headers: { 'Content-Type': 'text/event-stream' },
        });
      }),
    );

    const queryClient = createTestQueryClient();
    render(
      createElement(
        QueryClientProvider,
        { client: queryClient },
        createElement(MemoryRouter, null, createElement(StreamHarness)),
      ),
    );

    await waitFor(() => {
      expect(useRealtimeStore.getState().notificationUnread).toBe(7);
    });
    expect(refreshCalls).toBe(1);
    expect(seenAuthHeaders).toEqual([
      'Bearer expired-access-token',
      'Bearer fresh-access-token',
    ]);
  });
});
