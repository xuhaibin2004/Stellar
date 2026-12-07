import { create } from 'zustand';
import type { Id } from '@/types/api';

export type RealtimeConnectionStatus =
  | 'idle'
  | 'connecting'
  | 'connected'
  | 'reconnecting'
  | 'disconnected';

interface RealtimeState {
  notificationUnread: number;
  messageUnread: number;
  connectionStatus: RealtimeConnectionStatus;
  /** 当前正打开浏览的私信会话 ID，用于判断是否自动标已读并免弹窗 */
  activeConversationId: Id | null;
  /** 是否已收到过 SSE 实时通知未读数（防止初始 REST 兜底竞态覆盖） */
  hasRealtimeNotificationSync: boolean;
  /** 是否已收到过 SSE 实时私信未读数 */
  hasRealtimeMessageSync: boolean;
  setNotificationUnread: (count: number, fromRealtime?: boolean) => void;
  setMessageUnread: (count: number, fromRealtime?: boolean) => void;
  setConnectionStatus: (status: RealtimeConnectionStatus) => void;
  setActiveConversationId: (id: Id | null) => void;
  reset: () => void;
}

export const useRealtimeStore = create<RealtimeState>()((set) => ({
  notificationUnread: 0,
  messageUnread: 0,
  connectionStatus: 'idle',
  activeConversationId: null,
  hasRealtimeNotificationSync: false,
  hasRealtimeMessageSync: false,
  setNotificationUnread: (count, fromRealtime = false) =>
    set((state) => ({
      notificationUnread: Math.max(0, count),
      hasRealtimeNotificationSync:
        state.hasRealtimeNotificationSync || fromRealtime,
    })),
  setMessageUnread: (count, fromRealtime = false) =>
    set((state) => ({
      messageUnread: Math.max(0, count),
      hasRealtimeMessageSync: state.hasRealtimeMessageSync || fromRealtime,
    })),
  setConnectionStatus: (connectionStatus) => set({ connectionStatus }),
  setActiveConversationId: (activeConversationId) =>
    set({ activeConversationId }),
  reset: () =>
    set({
      notificationUnread: 0,
      messageUnread: 0,
      connectionStatus: 'idle',
      activeConversationId: null,
      hasRealtimeNotificationSync: false,
      hasRealtimeMessageSync: false,
    }),
}));
