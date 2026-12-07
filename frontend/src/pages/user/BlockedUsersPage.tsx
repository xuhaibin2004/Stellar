import { useState } from 'react';
import { Link } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ShieldBan, ShieldCheck } from 'lucide-react';
import { listMyBlocks, unblockUser } from '@/api/social';
import { Avatar } from '@/components/content/PostCard';
import { SettingsNavTabs } from '@/components/common/SettingsNavTabs';
import { EmptyState } from '@/components/common/EmptyState';
import { ErrorState, ListSkeleton } from '@/components/common/LoadingSkeleton';
import { Pagination } from '@/components/content/Pagination';
import type { Id, PageResult } from '@/types/api';
import type { BlockedUserItem } from '@/types/social';
import { formatDateTime } from '@/utils/format';
import { toast } from 'sonner';

/** 我的屏蔽名单管理页：/settings/blocks（需登录）。 */
export function BlockedUsersPage() {
  const queryClient = useQueryClient();
  const [page, setPage] = useState(1);

  const blocks = useQuery({
    queryKey: ['my-blocks', page],
    queryFn: () => listMyBlocks(page, 10),
  });

  const unblock = useMutation({
    mutationFn: (userId: Id) => unblockUser(userId),
    onSuccess: (_res, userId) => {
      queryClient.setQueryData<PageResult<BlockedUserItem>>(
        ['my-blocks', page],
        (old) => {
          if (!old) return old;
          return {
            ...old,
            list: old.list.filter((item) => item.id !== userId),
            total: Math.max(0, old.total - 1),
          };
        },
      );
      void queryClient.invalidateQueries({ queryKey: ['my-blocks'] });
      void queryClient.invalidateQueries({
        queryKey: ['user-profile', userId],
      });
      toast.success('已解除拉黑');
    },
    onError: (error: Error) => {
      toast.error(error.message || '解除拉黑失败');
    },
  });

  return (
    <div className="mx-auto max-w-2xl">
      <h1 className="mb-4 text-xl font-semibold text-slate-900 dark:text-slate-100">
        屏蔽名单管理
      </h1>

      <SettingsNavTabs />

      {blocks.isLoading ? (
        <ListSkeleton rows={4} />
      ) : blocks.isError ? (
        <ErrorState
          message={
            blocks.error instanceof Error
              ? blocks.error.message
              : '屏蔽名单加载失败'
          }
          onRetry={() => void blocks.refetch()}
        />
      ) : !blocks.data || blocks.data.list.length === 0 ? (
        <EmptyState
          icon={
            <ShieldBan className="h-10 w-10 text-slate-300 dark:text-slate-600" />
          }
          title="暂无屏蔽用户"
          description="你拉黑的用户会显示在这里，随时可以解除拉黑"
        />
      ) : (
        <div className="space-y-3">
          {blocks.data.list.map((item) => (
            <div
              key={item.id}
              className="flex items-center justify-between gap-4 rounded-xl border border-slate-200 bg-white p-4 dark:border-slate-800 dark:bg-slate-900"
            >
              <Link
                to={`/users/${item.id}`}
                className="flex min-w-0 flex-1 items-center gap-3"
              >
                <Avatar
                  nickname={item.nickname}
                  avatarUrl={item.avatarUrl}
                  size="md"
                />
                <div className="min-w-0 flex-1">
                  <div className="truncate text-sm font-semibold text-slate-900 hover:text-brand-600 dark:text-slate-100">
                    {item.nickname}
                  </div>
                  {item.bio && (
                    <p className="mt-0.5 truncate text-xs text-slate-500 dark:text-slate-400">
                      {item.bio}
                    </p>
                  )}
                  <p className="mt-1 text-[11px] text-slate-400">
                    拉黑于 {formatDateTime(item.blockedAt)}
                  </p>
                </div>
              </Link>

              <button
                type="button"
                onClick={() => unblock.mutate(item.id)}
                disabled={unblock.isPending}
                className="inline-flex shrink-0 items-center gap-1.5 rounded-lg border border-slate-300 px-3 py-1.5 text-xs font-medium text-slate-700 transition hover:bg-slate-50 disabled:opacity-50 dark:border-slate-600 dark:text-slate-200 dark:hover:bg-slate-800"
              >
                <ShieldCheck className="h-3.5 w-3.5" />
                解除拉黑
              </button>
            </div>
          ))}

          <Pagination
            page={blocks.data.page}
            pageSize={blocks.data.pageSize}
            total={blocks.data.total}
            onChange={setPage}
            className="pt-4"
          />
        </div>
      )}
    </div>
  );
}
