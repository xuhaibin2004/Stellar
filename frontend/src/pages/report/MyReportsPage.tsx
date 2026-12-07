import { useState } from 'react';
import { Link } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { ExternalLink, Flag } from 'lucide-react';
import { listMyReports } from '@/api/report';
import { EmptyState } from '@/components/common/EmptyState';
import { ErrorState, ListSkeleton } from '@/components/common/LoadingSkeleton';
import { Pagination } from '@/components/content/Pagination';
import { formatDateTime } from '@/utils/format';
import {
  REPORT_REASON_LABELS,
  REPORT_STATUS_META,
  REPORT_TARGET_LABELS,
  resolveGovernanceTargetLink,
} from '@/utils/governanceLabels';
import { cn } from '@/utils/cn';

/** 我的举报记录：/reports/mine（需登录）。 */
export function MyReportsPage() {
  const [page, setPage] = useState(1);

  const reports = useQuery({
    queryKey: ['my-reports', page],
    queryFn: () => listMyReports(page, 10),
  });

  return (
    <div className="mx-auto max-w-4xl">
      <div className="mb-4 flex items-center gap-2">
        <Flag className="h-5 w-5 text-brand-600 dark:text-brand-400" />
        <h1 className="text-xl font-semibold text-slate-900 dark:text-slate-100">
          我的举报记录
        </h1>
      </div>

      {reports.isLoading ? (
        <ListSkeleton rows={4} />
      ) : reports.isError || !reports.data ? (
        <ErrorState
          message={
            reports.error instanceof Error
              ? reports.error.message
              : '举报记录加载失败'
          }
          onRetry={() => void reports.refetch()}
        />
      ) : reports.data.list.length === 0 ? (
        <EmptyState
          icon={<Flag className="h-10 w-10 text-slate-300 dark:text-slate-600" />}
          title="还没有提交过举报"
          description="当你举报违规内容或私信时，处理进度会展示在这里。"
          action={{ label: '回到首页', to: '/' }}
        />
      ) : (
        <div className="space-y-3">
          {reports.data.list.map((item) => {
            const statusMeta = REPORT_STATUS_META[item.status] ?? {
              label: item.status,
              badgeClass:
                'bg-slate-100 text-slate-600 dark:bg-slate-800 dark:text-slate-300',
            };
            const targetHref = resolveGovernanceTargetLink(
              item.targetType,
              item.targetId,
              item.contextId,
            );
            return (
              <div
                key={item.id}
                className="rounded-xl border border-slate-200 bg-white p-5 dark:border-slate-800 dark:bg-slate-900"
              >
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <div className="flex flex-wrap items-center gap-2">
                    <span className="rounded bg-slate-100 px-2 py-0.5 text-xs font-medium text-slate-700 dark:bg-slate-800 dark:text-slate-200">
                      {REPORT_TARGET_LABELS[item.targetType] ?? item.targetType}
                    </span>
                    <span className="text-xs font-medium text-rose-600 dark:text-rose-400">
                      {REPORT_REASON_LABELS[item.reason] ?? item.reason}
                    </span>
                  </div>

                  <span
                    className={cn(
                      'rounded-full px-2.5 py-0.5 text-xs font-medium',
                      statusMeta.badgeClass,
                    )}
                  >
                    {statusMeta.label}
                  </span>
                </div>

                <div className="mt-2.5 flex flex-wrap items-center gap-2 text-sm text-slate-800 dark:text-slate-200">
                  <span className="font-medium">
                    {item.targetTitle ?? `${item.targetType} #${item.targetId}`}
                  </span>
                  {targetHref && (
                    <Link
                      to={targetHref}
                      className="inline-flex items-center gap-0.5 text-xs text-brand-600 hover:underline dark:text-brand-400"
                    >
                      查看对象
                      <ExternalLink className="h-3 w-3" />
                    </Link>
                  )}
                </div>

                {item.description && (
                  <p className="mt-1.5 text-xs text-slate-500 dark:text-slate-400">
                    补充说明：{item.description}
                  </p>
                )}

                {item.handleNote && (
                  <div className="mt-3 rounded-lg bg-slate-50 px-3 py-2 text-xs text-slate-600 dark:bg-slate-800/70 dark:text-slate-300">
                    处理说明：{item.handleNote}
                  </div>
                )}

                <div className="mt-3 flex flex-wrap gap-x-4 gap-y-1 text-xs text-slate-400">
                  <span>提交于 {formatDateTime(item.createdAt)}</span>
                  {item.handledAt && (
                    <span>处理于 {formatDateTime(item.handledAt)}</span>
                  )}
                </div>
              </div>
            );
          })}

          <Pagination
            page={reports.data.page}
            pageSize={reports.data.pageSize}
            total={reports.data.total}
            onChange={setPage}
            className="pt-3"
          />
        </div>
      )}
    </div>
  );
}
