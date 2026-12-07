import { Link } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { Award } from 'lucide-react';
import { listBadges } from '@/api/growth';
import { BadgeGrid } from '@/components/social/BadgeGrid';
import { EmptyState } from '@/components/common/EmptyState';
import { ErrorState, ListSkeleton } from '@/components/common/LoadingSkeleton';
import { useAuthStore } from '@/stores/authStore';

/** 全站徽章图鉴页：/badges（公开可访问）。 */
export function BadgesPage() {
  const currentUser = useAuthStore((state) => state.user);
  const userId = currentUser?.id;

  const query = useQuery({
    queryKey: ['badges', userId ?? 'catalog'],
    queryFn: () => listBadges(userId),
  });

  const badges = query.data ?? [];
  const earnedCount = badges.filter((b) => b.earned).length;
  const progress =
    badges.length > 0 ? Math.round((earnedCount / badges.length) * 100) : 0;

  return (
    <div className="mx-auto max-w-5xl">
      <div className="mb-6 rounded-xl border border-slate-200 bg-white p-6 dark:border-slate-800 dark:bg-slate-900">
        <div className="flex flex-wrap items-center justify-between gap-4">
          <div className="flex items-center gap-3">
            <span className="flex h-11 w-11 items-center justify-center rounded-xl bg-amber-100 text-amber-600 dark:bg-amber-950/60 dark:text-amber-300">
              <Award className="h-6 w-6" />
            </span>
            <div>
              <h1 className="text-xl font-semibold text-slate-900 dark:text-slate-100">
                社区徽章图鉴
              </h1>
              <p className="mt-0.5 text-sm text-slate-500 dark:text-slate-400">
                记录你在繁星阁的每一次创作、互动与成长里程碑
              </p>
            </div>
          </div>

          {userId ? (
            <div className="text-right">
              <div className="text-sm font-semibold text-slate-900 dark:text-slate-100">
                已解锁 {earnedCount} / {badges.length} 枚徽章
              </div>
              <div className="mt-1.5 h-2 w-44 overflow-hidden rounded-full bg-slate-100 dark:bg-slate-800">
                <div
                  className="h-full rounded-full bg-amber-500 transition-all"
                  style={{ width: `${progress}%` }}
                />
              </div>
            </div>
          ) : (
            <Link
              to="/login"
              className="rounded-lg bg-brand-600 px-4 py-2 text-sm font-medium text-white hover:bg-brand-700"
            >
              登录查看个人解锁进度
            </Link>
          )}
        </div>
      </div>

      {query.isLoading ? (
        <ListSkeleton rows={4} />
      ) : query.isError ? (
        <ErrorState
          message={
            query.error instanceof Error ? query.error.message : '徽章加载失败'
          }
          onRetry={() => void query.refetch()}
        />
      ) : badges.length === 0 ? (
        <EmptyState title="暂无可用徽章" />
      ) : (
        <BadgeGrid badges={badges} />
      )}
    </div>
  );
}
