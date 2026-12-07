import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Bell, CheckCheck, FileText, Settings } from 'lucide-react';
import {
  listNotifications,
  markAllNotificationsRead,
  markNotificationRead,
} from '@/api/notification';
import { NotificationItemCard } from '@/components/notification/NotificationItemCard';
import { EmptyState } from '@/components/common/EmptyState';
import { ErrorState, ListSkeleton } from '@/components/common/LoadingSkeleton';
import { Pagination } from '@/components/content/Pagination';
import { useRealtimeStore } from '@/stores/realtimeStore';
import type { Id } from '@/types/api';
import type {
  NotificationListResponse,
  NotificationResponse,
} from '@/types/notification';
import { cn } from '@/utils/cn';
import { toast } from 'sonner';

/** 站内通知中心：/notifications（需登录）。 */
export function NotificationsPage() {
  const queryClient = useQueryClient();
  const setNotificationUnread = useRealtimeStore(
    (state) => state.setNotificationUnread,
  );
  const unreadTotal = useRealtimeStore((state) => state.notificationUnread);

  const [unreadOnly, setUnreadOnly] = useState(false);
  const [page, setPage] = useState(1);

  const query = useQuery({
    queryKey: ['notifications', { unreadOnly, page }],
    queryFn: () => listNotifications({ page, pageSize: 10, unreadOnly }),
  });

  useEffect(() => {
    if (query.data) {
      setNotificationUnread(query.data.unreadCount);
    }
  }, [query.data, setNotificationUnread]);

  const markOne = useMutation({
    mutationFn: (id: Id) => markNotificationRead(id),
    onSuccess: (res, id) => {
      setNotificationUnread(res.unreadCount);
      queryClient.setQueriesData<NotificationListResponse>(
        { queryKey: ['notifications'] },
        (old) => {
          if (!old) return old;
          return {
            ...old,
            unreadCount: res.unreadCount,
            list: old.list.map((item) =>
              item.id === id ? { ...item, isRead: true } : item,
            ),
          };
        },
      );
      void queryClient.invalidateQueries({ queryKey: ['notifications'] });
    },
  });

  const markAll = useMutation({
    mutationFn: markAllNotificationsRead,
    onSuccess: (res) => {
      setNotificationUnread(res.unreadCount);
      toast.success('已全部标为已读');
      void queryClient.invalidateQueries({ queryKey: ['notifications'] });
    },
    onError: (error: Error) => {
      toast.error(error.message || '操作失败');
    },
  });

  const handleNavigateBefore = async (notification: NotificationResponse) => {
    if (notification.isRead) return;
    try {
      await markOne.mutateAsync(notification.id);
    } catch {
      // 即使标已读短暂失败也不阻塞跳转
    }
  };

  return (
    <div className="mx-auto max-w-4xl">
      {/* 顶栏 */}
      <div className="mb-5 flex flex-wrap items-center justify-between gap-3">
        <div className="flex items-center gap-2.5">
          <h1 className="text-xl font-semibold text-slate-900 dark:text-slate-100">
            通知中心
          </h1>
          {unreadTotal > 0 && (
            <span className="rounded-full bg-rose-50 px-2.5 py-0.5 text-xs font-medium text-rose-600 dark:bg-rose-950/50 dark:text-rose-300">
              {unreadTotal} 条未读
            </span>
          )}
        </div>

        <div className="flex flex-wrap items-center gap-2">
          <Link
            to="/notifications/digests"
            className="inline-flex items-center gap-1.5 rounded-lg border border-slate-200 bg-white px-3 py-1.5 text-sm text-slate-700 hover:bg-slate-50 dark:border-slate-700 dark:bg-slate-900 dark:text-slate-200 dark:hover:bg-slate-800"
          >
            <FileText className="h-4 w-4" />
            通知摘要
          </Link>
          <Link
            to="/settings/notifications"
            className="inline-flex items-center gap-1.5 rounded-lg border border-slate-200 bg-white px-3 py-1.5 text-sm text-slate-700 hover:bg-slate-50 dark:border-slate-700 dark:bg-slate-900 dark:text-slate-200 dark:hover:bg-slate-800"
          >
            <Settings className="h-4 w-4" />
            通知偏好
          </Link>
        </div>
      </div>

      {/* 筛选与全量操作 */}
      <div className="mb-4 flex flex-wrap items-center justify-between gap-3 rounded-xl border border-slate-200 bg-white p-2 dark:border-slate-800 dark:bg-slate-900">
        <div className="flex items-center gap-1">
          {[
            { value: false, label: '全部通知' },
            { value: true, label: '仅看未读' },
          ].map((tab) => (
            <button
              key={String(tab.value)}
              type="button"
              onClick={() => {
                setUnreadOnly(tab.value);
                setPage(1);
              }}
              className={cn(
                'rounded-lg px-3.5 py-1.5 text-sm font-medium transition',
                unreadOnly === tab.value
                  ? 'bg-brand-600 text-white'
                  : 'text-slate-600 hover:bg-slate-100 dark:text-slate-300 dark:hover:bg-slate-800',
              )}
            >
              {tab.label}
            </button>
          ))}
        </div>

        <button
          type="button"
          onClick={() => markAll.mutate()}
          disabled={markAll.isPending || unreadTotal === 0}
          className="inline-flex items-center gap-1.5 rounded-lg px-3 py-1.5 text-sm font-medium text-brand-600 transition hover:bg-brand-50 disabled:cursor-not-allowed disabled:opacity-40 dark:text-brand-400 dark:hover:bg-brand-950/40"
        >
          <CheckCheck className="h-4 w-4" />
          {markAll.isPending ? '处理中…' : '全部标为已读'}
        </button>
      </div>

      {/* 列表 */}
      {query.isLoading ? (
        <ListSkeleton rows={5} />
      ) : query.isError ? (
        <ErrorState
          message={
            query.error instanceof Error
              ? query.error.message
              : '通知加载失败'
          }
          onRetry={() => void query.refetch()}
        />
      ) : !query.data || query.data.list.length === 0 ? (
        <EmptyState
          icon={<Bell className="h-10 w-10 text-slate-300 dark:text-slate-600" />}
          title={unreadOnly ? '暂无未读通知' : '还没有任何通知'}
          description={
            unreadOnly
              ? '你已查看全部最新消息'
              : '互动、关注、问答与系统消息会第一时间出现在这里'
          }
        />
      ) : (
        <div className="space-y-2.5">
          {query.data.list.map((item) => (
            <NotificationItemCard
              key={item.id}
              notification={item}
              onMarkRead={(id) => markOne.mutateAsync(id)}
              onNavigateBefore={handleNavigateBefore}
            />
          ))}
          <Pagination
            page={query.data.page}
            pageSize={query.data.pageSize}
            total={query.data.total}
            onChange={setPage}
            className="pt-4"
          />
        </div>
      )}
    </div>
  );
}
