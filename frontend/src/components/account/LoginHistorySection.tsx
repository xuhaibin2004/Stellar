import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { History } from 'lucide-react';
import { listLoginHistory } from '@/api/account';
import { EmptyState } from '@/components/common/EmptyState';
import { ErrorState, ListSkeleton } from '@/components/common/LoadingSkeleton';
import { Pagination } from '@/components/content/Pagination';
import type { LoginHistoryResult } from '@/types/account';
import { formatDateTime } from '@/utils/format';
import { cn } from '@/utils/cn';

const RESULT_FILTERS: { value: LoginHistoryResult | ''; label: string }[] = [
  { value: '', label: '全部结果' },
  { value: 'SUCCESS', label: '登录成功' },
  { value: 'FAILED', label: '验证失败' },
  { value: 'BLOCKED', label: '已被拦截' },
  { value: 'CHALLENGE', label: '2FA 挑战' },
  { value: 'RATE_LIMITED', label: '触发限流' },
];

const DAYS_FILTERS: { value: number | undefined; label: string }[] = [
  { value: undefined, label: '全部记录' },
  { value: 7, label: '近 7 天' },
  { value: 1, label: '近 1 天' },
];

function getResultBadgeClass(result: string) {
  switch (result) {
    case 'SUCCESS':
      return 'bg-emerald-50 text-emerald-700 dark:bg-emerald-950/60 dark:text-emerald-300';
    case 'FAILED':
    case 'BLOCKED':
      return 'bg-rose-50 text-rose-700 dark:bg-rose-950/60 dark:text-rose-300';
    case 'CHALLENGE':
      return 'bg-sky-50 text-sky-700 dark:bg-sky-950/60 dark:text-sky-300';
    case 'RATE_LIMITED':
      return 'bg-amber-50 text-amber-700 dark:bg-amber-950/60 dark:text-amber-300';
    default:
      return 'bg-slate-100 text-slate-600 dark:bg-slate-800 dark:text-slate-300';
  }
}

/** 本人登录历史查询分区。 */
export function LoginHistorySection() {
  const [page, setPage] = useState(1);
  const [result, setResult] = useState<LoginHistoryResult | ''>('');
  const [days, setDays] = useState<number | undefined>(undefined);

  const history = useQuery({
    queryKey: ['account-login-history', page, result, days],
    queryFn: () => listLoginHistory({ page, pageSize: 10, result, days }),
  });

  const retentionDays = history.data?.retentionDays ?? 30;

  return (
    <section className="rounded-xl border border-slate-200 bg-white p-6 dark:border-slate-800 dark:bg-slate-900">
      <div className="mb-4 flex flex-wrap items-center justify-between gap-2">
        <div className="flex items-center gap-2">
          <History className="h-5 w-5 text-brand-600 dark:text-brand-400" />
          <h2 className="text-base font-semibold text-slate-900 dark:text-slate-100">
            登录历史
          </h2>
        </div>
        <span className="text-xs text-slate-400">
          仅保留近 {retentionDays} 天记录，IP 已脱敏保护
        </span>
      </div>

      {/* 筛选栏 */}
      <div className="mb-4 flex flex-wrap items-center justify-between gap-3">
        <div className="flex flex-wrap gap-1.5">
          {RESULT_FILTERS.map((opt) => (
            <button
              key={opt.label}
              type="button"
              onClick={() => {
                setResult(opt.value);
                setPage(1);
              }}
              className={cn(
                'rounded-lg px-2.5 py-1 text-xs font-medium transition',
                result === opt.value
                  ? 'bg-brand-600 text-white'
                  : 'bg-slate-100 text-slate-600 hover:bg-slate-200 dark:bg-slate-800 dark:text-slate-300 dark:hover:bg-slate-700',
              )}
            >
              {opt.label}
            </button>
          ))}
        </div>

        <div className="flex items-center gap-1 rounded-lg bg-slate-100 p-0.5 dark:bg-slate-800">
          {DAYS_FILTERS.map((opt) => (
            <button
              key={opt.label}
              type="button"
              onClick={() => {
                setDays(opt.value);
                setPage(1);
              }}
              className={cn(
                'rounded-md px-2.5 py-1 text-xs font-medium transition',
                days === opt.value
                  ? 'bg-white text-slate-900 shadow-xs dark:bg-slate-900 dark:text-slate-100'
                  : 'text-slate-500 hover:text-slate-800 dark:text-slate-400',
              )}
            >
              {opt.label}
            </button>
          ))}
        </div>
      </div>

      {history.isLoading ? (
        <ListSkeleton rows={4} />
      ) : history.isError || !history.data ? (
        <ErrorState
          message={
            history.error instanceof Error
              ? history.error.message
              : '登录历史加载失败'
          }
          onRetry={() => void history.refetch()}
        />
      ) : history.data.list.length === 0 ? (
        <EmptyState title="暂无符合条件的登录记录" className="py-10" />
      ) : (
        <div className="space-y-4">
          <div className="overflow-x-auto rounded-xl border border-slate-200 dark:border-slate-800">
            <table className="w-full min-w-[600px] border-collapse text-left text-sm">
              <thead className="bg-slate-50 text-xs text-slate-500 dark:bg-slate-800/70 dark:text-slate-400">
                <tr>
                  <th className="px-4 py-2.5 font-medium">结果</th>
                  <th className="px-4 py-2.5 font-medium">详情 / 原因</th>
                  <th className="px-4 py-2.5 font-medium">设备</th>
                  <th className="px-4 py-2.5 font-medium">IP（脱敏）</th>
                  <th className="px-4 py-2.5 font-medium">时间</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100 dark:divide-slate-800">
                {history.data.list.map((item) => (
                  <tr key={item.id} className="hover:bg-slate-50/70 dark:hover:bg-slate-800/40">
                    <td className="px-4 py-3">
                      <span
                        className={cn(
                          'inline-block rounded-full px-2.5 py-0.5 text-xs font-medium',
                          getResultBadgeClass(item.result),
                        )}
                      >
                        {item.resultLabel}
                      </span>
                    </td>
                    <td className="px-4 py-3 text-xs text-slate-600 dark:text-slate-300">
                      <div>{item.reasonLabel ?? item.reason ?? '—'}</div>
                      {item.accountMasked && (
                        <div className="mt-0.5 text-[11px] text-slate-400">
                          账号：{item.accountMasked}
                        </div>
                      )}
                    </td>
                    <td className="px-4 py-3 text-xs text-slate-700 dark:text-slate-200">
                      <div>{item.deviceLabel}</div>
                      {item.userAgent && (
                        <div className="mt-0.5 max-w-[200px] truncate text-[11px] text-slate-400">
                          {item.userAgent}
                        </div>
                      )}
                    </td>
                    <td className="px-4 py-3 font-mono text-xs text-slate-500 dark:text-slate-400">
                      {item.ipMasked ?? '—'}
                    </td>
                    <td className="px-4 py-3 text-xs text-slate-500 dark:text-slate-400">
                      {formatDateTime(item.createdAt)}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>

          <Pagination
            page={history.data.page}
            pageSize={history.data.pageSize}
            total={history.data.total}
            onChange={setPage}
          />
        </div>
      )}
    </section>
  );
}
