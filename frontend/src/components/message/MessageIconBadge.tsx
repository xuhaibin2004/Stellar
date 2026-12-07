import { useEffect } from 'react';
import { Link } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { Mail } from 'lucide-react';
import { getMessageUnreadCount } from '@/api/message';
import { useAuthStore } from '@/stores/authStore';
import { useRealtimeStore } from '@/stores/realtimeStore';

function formatBadgeCount(count: number): string {
  return count > 99 ? '99+' : String(count);
}

/** 顶栏私信信封图标及未读数字角标。 */
export function MessageIconBadge() {
  const isLoggedIn = Boolean(useAuthStore((state) => state.accessToken));
  const unread = useRealtimeStore((state) => state.messageUnread);
  const hasRealtimeSync = useRealtimeStore(
    (state) => state.hasRealtimeMessageSync,
  );
  const setMessageUnread = useRealtimeStore((state) => state.setMessageUnread);

  const initial = useQuery({
    queryKey: ['messages-unread-count'],
    queryFn: getMessageUnreadCount,
    enabled: isLoggedIn && !hasRealtimeSync,
    staleTime: 30_000,
  });

  useEffect(() => {
    if (!hasRealtimeSync && initial.data !== undefined) {
      setMessageUnread(initial.data.count);
    }
  }, [hasRealtimeSync, initial.data, setMessageUnread]);

  return (
    <Link
      to="/messages"
      aria-label={unread > 0 ? `私信（${unread} 条未读）` : '私信'}
      title="私信"
      className="relative rounded-lg p-2 text-slate-500 hover:bg-slate-100 hover:text-slate-800 dark:text-slate-400 dark:hover:bg-slate-800 dark:hover:text-slate-200"
    >
      <Mail className="h-4 w-4" />
      {unread > 0 && (
        <span
          data-testid="message-unread-badge"
          className="absolute -top-0.5 -right-0.5 flex h-4 min-w-4 items-center justify-center rounded-full bg-rose-600 px-1 text-[10px] leading-none font-semibold text-white"
        >
          {formatBadgeCount(unread)}
        </span>
      )}
    </Link>
  );
}
