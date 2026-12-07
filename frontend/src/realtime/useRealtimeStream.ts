import { useEffect } from 'react';
import { useNavigate } from 'react-router-dom';
import { useQueryClient, type InfiniteData } from '@tanstack/react-query';
import { toast } from 'sonner';
import {
  ensureFreshAccessToken,
  triggerSessionExpired,
} from '@/api/client';
import {
  getConversationMessages,
  markConversationRead,
} from '@/api/message';
import { useAuthStore } from '@/stores/authStore';
import { useRealtimeStore } from '@/stores/realtimeStore';
import type { Id, PageResult } from '@/types/api';
import type { ConversationDetail, ConversationItem, MessageView } from '@/types/message';
import type { NotificationResponse } from '@/types/notification';
import { resolveNotificationLink } from '@/utils/notificationLink';
import { createSseClient, type SseFrame } from './sseClient';

interface UnreadEventPayload {
  count: number;
}

interface NotificationEventPayload {
  notification: NotificationResponse;
  unreadCount: number;
}

export interface MessageEventPayload {
  conversationId: Id;
  messageId: Id;
  senderId: Id;
  senderNickname: string;
  preview: string;
  createdAt: string;
  unreadCount: number;
}

export interface MessageRecalledEventPayload {
  conversationId: Id;
  messageId: Id;
  senderId: Id;
  recalledAt: string;
  wasLastMessage: boolean;
  lastMessagePreview: string | null;
  unreadCount: number;
}

interface MessageUnreadEventPayload {
  conversationId: Id;
  totalUnreadCount: number;
}

function parseJson<T>(raw: string): T | null {
  if (!raw) return null;
  try {
    return JSON.parse(raw) as T;
  } catch {
    return null;
  }
}

/**
 * 把接收到的 `message_recalled` 事件原地同步到聊天页和会话列表缓存。
 */
export function applyMessageRecalledToCache(
  queryClient: ReturnType<typeof useQueryClient>,
  payload: MessageRecalledEventPayload,
) {
  queryClient.setQueriesData<ConversationDetail>(
    { queryKey: ['conversation-messages', payload.conversationId] },
    (old) => {
      if (!old) return old;
      return {
        ...old,
        messages: old.messages.map((msg) =>
          msg.id === payload.messageId
            ? {
                ...msg,
                status: 'RECALLED',
                isRecalled: true,
                recalledAt: payload.recalledAt,
                content: '该消息已撤回',
              }
            : msg,
        ),
      };
    },
  );

  queryClient.setQueriesData<PageResult<ConversationItem>>(
    { queryKey: ['conversations'] },
    (old) => {
      if (!old) return old;
      return {
        ...old,
        list: old.list.map((conv) => {
          if (conv.id !== payload.conversationId) return conv;
          return {
            ...conv,
            ...(payload.wasLastMessage
              ? {
                  lastMessageStatus: 'RECALLED' as const,
                  lastMessagePreview:
                    payload.lastMessagePreview ?? '该消息已撤回',
                  lastMessageSenderId: payload.senderId,
                }
              : {}),
          };
        }),
      };
    },
  );

  // 兼容 InfiniteData 形式缓存
  queryClient.setQueriesData<InfiniteData<PageResult<ConversationItem>>>(
    { queryKey: ['conversations-infinite'] },
    (old) => old,
  );
}

/**
 * 全局 SSE 实时推送引擎：挂载在 AppLayout 内，监听登录态并自动管理连接、重连与缓存同步。
 */
export function useRealtimeStream() {
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const isLoggedIn = useAuthStore((state) => Boolean(state.accessToken));
  const userId = useAuthStore((state) => state.user?.id ?? null);

  useEffect(() => {
    if (!isLoggedIn || !userId) {
      useRealtimeStore.getState().reset();
      return;
    }

    const handleFrame = (frame: SseFrame) => {
      const store = useRealtimeStore.getState();

      switch (frame.event) {
        case 'unread': {
          const payload = parseJson<UnreadEventPayload>(frame.data);
          if (payload && typeof payload.count === 'number') {
            store.setNotificationUnread(payload.count, true);
          }
          break;
        }

        case 'notification': {
          const payload = parseJson<NotificationEventPayload>(frame.data);
          if (!payload) break;
          if (typeof payload.unreadCount === 'number') {
            store.setNotificationUnread(payload.unreadCount, true);
          }
          void queryClient.invalidateQueries({ queryKey: ['notifications'] });
          if (payload.notification) {
            const target = resolveNotificationLink(payload.notification);
            toast.info(payload.notification.content, {
              action: {
                label: '查看',
                onClick: () => navigate(target),
              },
            });
          }
          break;
        }

        case 'message': {
          const payload = parseJson<MessageEventPayload>(frame.data);
          if (!payload) break;

          const isCurrentConversation =
            store.activeConversationId === payload.conversationId;

          if (isCurrentConversation) {
            // 当前已打开该会话：立即拉取最新一页并合并至缓存，同时标已读
            void getConversationMessages(payload.conversationId, undefined, 30)
              .then((fresh) => {
                queryClient.setQueryData<ConversationDetail>(
                  ['conversation-messages', payload.conversationId],
                  (prev) => {
                    if (!prev) {
                      return {
                        ...fresh,
                        messages: [...fresh.messages].reverse(),
                      };
                    }
                    const incomingAsc = [...fresh.messages].reverse();
                    const existingMap = new Map<string, MessageView>();
                    for (const m of prev.messages) {
                      existingMap.set(m.id, m);
                    }
                    for (const m of incomingAsc) {
                      existingMap.set(m.id, m);
                    }
                    const merged = Array.from(existingMap.values()).sort(
                      (a, b) =>
                        a.id.length !== b.id.length
                          ? a.id.length - b.id.length
                          : a.id.localeCompare(b.id),
                    );
                    return {
                      ...prev,
                      conversation: fresh.conversation,
                      messages: merged,
                    };
                  },
                );
              })
              .catch(() => {
                void queryClient.invalidateQueries({
                  queryKey: ['conversation-messages', payload.conversationId],
                });
              });

            void markConversationRead(payload.conversationId)
              .then((res) => {
                useRealtimeStore
                  .getState()
                  .setMessageUnread(res.unreadCount, true);
                void queryClient.invalidateQueries({
                  queryKey: ['conversations'],
                });
              })
              .catch(() => {});
          } else {
            if (typeof payload.unreadCount === 'number') {
              store.setMessageUnread(payload.unreadCount, true);
            }
            void queryClient.invalidateQueries({ queryKey: ['conversations'] });
            toast.info(`${payload.senderNickname}：${payload.preview}`, {
              action: {
                label: '回复',
                onClick: () => navigate(`/messages/${payload.conversationId}`),
              },
            });
          }
          break;
        }

        case 'message_recalled': {
          const payload = parseJson<MessageRecalledEventPayload>(frame.data);
          if (!payload) break;
          if (typeof payload.unreadCount === 'number') {
            store.setMessageUnread(payload.unreadCount, true);
          }
          applyMessageRecalledToCache(queryClient, payload);
          void queryClient.invalidateQueries({ queryKey: ['conversations'] });
          break;
        }

        case 'message_unread': {
          const payload = parseJson<MessageUnreadEventPayload>(frame.data);
          if (!payload) break;
          if (typeof payload.totalUnreadCount === 'number') {
            store.setMessageUnread(payload.totalUnreadCount, true);
          }
          void queryClient.invalidateQueries({ queryKey: ['conversations'] });
          break;
        }

        case 'announcement_popup': {
          void queryClient.invalidateQueries({
            queryKey: ['announcements-pending-popups'],
          });
          break;
        }

        case 'disconnect': {
          useAuthStore.getState().clear();
          useRealtimeStore.getState().reset();
          queryClient.clear();
          toast.error('当前会话已下线，请重新登录');
          navigate('/login', { replace: true });
          break;
        }

        default:
          break;
      }
    };

    const client = createSseClient({
      getAccessToken: () => useAuthStore.getState().accessToken,
      refreshAccessToken: (tokenUsed) => ensureFreshAccessToken(tokenUsed),
      onEvent: handleFrame,
      onStatusChange: (status) => {
        useRealtimeStore.getState().setConnectionStatus(status);
      },
      onAuthFailed: () => {
        useRealtimeStore.getState().reset();
        const handled = triggerSessionExpired();
        if (!handled) {
          useAuthStore.getState().clear();
          toast.error('登录已过期，请重新登录');
          navigate('/login', { replace: true });
        }
      },
    });

    client.start();

    return () => {
      client.stop();
    };
  }, [isLoggedIn, userId, navigate, queryClient]);
}
