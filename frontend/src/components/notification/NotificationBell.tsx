import { useEffect } from 'react';
import { Link } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { Bell } from 'lucide-react';
import { getNotificationUnreadCount } from '@/api/notification';
import { useAuthStore } from '@/stores/authStore';
import { useRealtimeStore } from '@/stores/realtimeStore';

function formatBadgeCount(count: number): string {
  return count > 99 ? '99+' : String(count);
}

/** 顶栏通知铃铛及未读数字角标。 */
export function NotificationBell() {
  const isLoggedIn = Boolean(useAuthStore((state) => state.accessToken));
  const unread = useRealtimeStore((state) => state.notificationUnread);
  const hasRealtimeSync = useRealtimeStore(
    (state) => state.hasRealtimeNotificationSync,
  );
  const setNotificationUnread = useRealtimeStore(
    (state) => state.setNotificationUnread,
  );

  // 若 SSE 尚未下发首帧 unread，则主动拉取一次 REST 兜底
  const fallback = useQuery({
    queryKey: ['notifications-unread-count'],
    queryFn: getNotificationUnreadCount,
    enabled: isLoggedIn && !hasRealtimeSync,
    staleTime: 30_000,
  });

  useEffect(() => {
    if (!hasRealtimeSync && fallback.data !== undefined) {
      setNotificationUnread(fallback.data.count);
    }
  }, [hasRealtimeSync, fallback.data, setNotificationUnread]);

  return (
    <Link
      to="/notifications"
      aria-label={unread > 0 ? `通知（${unread} 条未读）` : '通知'}
      title="通知"
      className="relative rounded-lg p-2 text-slate-500 hover:bg-slate-100 hover:text-slate-800 dark:text-slate-400 dark:hover:bg-slate-800 dark:hover:text-slate-200"
    >
      <Bell className="h-4 w-4" />
      {unread > 0 && (
        <span
          data-testid="notification-unread-badge"
          className="absolute -top-0.5 -right-0.5 flex h-4 min-w-4 items-center justify-center rounded-full bg-rose-600 px-1 text-[10px] leading-none font-semibold text-white"
        >
          {formatBadgeCount(unread)}
        </span>
      )}
    </Link>
  );
}
