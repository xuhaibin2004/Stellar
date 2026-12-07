import { Link, useNavigate, useParams } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { ArrowLeft, ChevronRight, Layers } from 'lucide-react';
import { getDigestDetail } from '@/api/notification';
import { DetailSkeleton, ErrorState } from '@/components/common/LoadingSkeleton';
import { EmptyState } from '@/components/common/EmptyState';
import { formatDateTime, formatRelative } from '@/utils/format';

/** 通知摘要详情页：/notifications/digests/:id（需登录）。 */
export function DigestDetailPage() {
  const { id = '' } = useParams();
  const navigate = useNavigate();

  const detail = useQuery({
    queryKey: ['notification-digest-detail', id],
    queryFn: () => getDigestDetail(id),
    enabled: Boolean(id),
  });

  if (detail.isLoading) return <DetailSkeleton />;
  if (detail.isError || !detail.data) {
    return (
      <ErrorState
        message={
          detail.error instanceof Error ? detail.error.message : '摘要不存在'
        }
        onRetry={() => void detail.refetch()}
      />
    );
  }

  const digest = detail.data;

  return (
    <div className="mx-auto max-w-4xl">
      <div className="mb-4">
        <Link
          to="/notifications/digests"
          className="inline-flex items-center gap-1 rounded-lg border border-slate-200 bg-white px-3 py-1.5 text-sm text-slate-600 hover:bg-slate-50 dark:border-slate-700 dark:bg-slate-900 dark:text-slate-300 dark:hover:bg-slate-800"
        >
          <ArrowLeft className="h-4 w-4" />
          返回摘要列表
        </Link>
      </div>

      {/* 摘要概览 */}
      <section className="mb-6 rounded-xl border border-slate-200 bg-white p-6 dark:border-slate-800 dark:bg-slate-900">
        <div className="flex flex-wrap items-center gap-2">
          <span className="rounded-full bg-brand-50 px-2.5 py-0.5 text-xs font-medium text-brand-700 dark:bg-brand-950/60 dark:text-brand-300">
            {digest.frequency === 'WEEKLY' ? '每周摘要' : '每日摘要'}
          </span>
          <span className="text-xs text-slate-400">
            生成于 {formatDateTime(digest.createdAt)}
          </span>
        </div>

        <h1 className="mt-2 text-xl font-semibold text-slate-900 dark:text-slate-100">
          统计周期：{formatDateTime(digest.periodStart)} ~{' '}
          {formatDateTime(digest.periodEnd)}
        </h1>

        <div className="mt-4 grid grid-cols-3 gap-3 border-t border-slate-100 pt-4 dark:border-slate-800">
          <div>
            <div className="text-lg font-semibold text-slate-900 dark:text-slate-100">
              {digest.notificationCount}
            </div>
            <div className="text-xs text-slate-500">未读通知数</div>
          </div>
          <div>
            <div className="text-lg font-semibold text-slate-900 dark:text-slate-100">
              {digest.actorCount}
            </div>
            <div className="text-xs text-slate-500">触发用户数</div>
          </div>
          <div>
            <div className="text-lg font-semibold text-slate-900 dark:text-slate-100">
              {digest.groupCount}
            </div>
            <div className="text-xs text-slate-500">聚合分组数</div>
          </div>
        </div>
      </section>

      {/* 分组明细 */}
      {digest.items.length === 0 ? (
        <EmptyState title="该摘要暂无分组明细" />
      ) : (
        <div className="space-y-3">
          {digest.items.map((item, idx) => {
            const target = item.targetPath || '/notifications';
            return (
              <button
                key={`${item.groupKey}-${idx}`}
                type="button"
                onClick={() => navigate(target)}
                className="flex w-full items-center justify-between gap-4 rounded-xl border border-slate-200 bg-white p-4 text-left transition hover:border-brand-300 dark:border-slate-800 dark:bg-slate-900 dark:hover:border-brand-700"
              >
                <div className="min-w-0 flex-1">
                  <div className="flex flex-wrap items-center gap-2">
                    <span className="inline-flex items-center gap-1 rounded-md bg-slate-100 px-2 py-0.5 text-xs font-medium text-slate-700 dark:bg-slate-800 dark:text-slate-300">
                      <Layers className="h-3 w-3" />
                      {item.label}
                    </span>
                    <span className="rounded-full bg-brand-50 px-2 py-0.5 text-xs font-medium text-brand-700 dark:bg-brand-950/60 dark:text-brand-300">
                      {item.count} 条
                    </span>
                    <time
                      dateTime={item.latestAt}
                      className="text-xs text-slate-400"
                    >
                      最新于 {formatRelative(item.latestAt)}
                    </time>
                  </div>
                  <p className="mt-2 truncate text-sm text-slate-700 dark:text-slate-300">
                    {item.sampleContent}
                  </p>
                </div>
                <ChevronRight className="h-4 w-4 shrink-0 text-slate-400" />
              </button>
            );
          })}
        </div>
      )}
    </div>
  );
}
