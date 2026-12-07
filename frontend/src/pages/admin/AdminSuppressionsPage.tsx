import { useState } from 'react';
import { Link } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { MailCheck, MailWarning, Unlock } from 'lucide-react';
import {
  listAdminSuppressions,
  releaseAdminSuppression,
} from '@/api/adminOps';
import { ConfirmDialog } from '@/components/common/ConfirmDialog';
import { EmptyState } from '@/components/common/EmptyState';
import { ErrorState, ListSkeleton } from '@/components/common/LoadingSkeleton';
import { Pagination } from '@/components/content/Pagination';
import type { EmailSuppressionAdminItem } from '@/types/adminOps';
import { SUPPRESSION_REASON_LABELS } from '@/utils/adminLabels';
import { formatDateTime } from '@/utils/format';
import { toast } from 'sonner';

/** 邮件退信抑制名单管理页：/admin/suppressions（仅 ADMIN）。 */
export function AdminSuppressionsPage() {
  const queryClient = useQueryClient();

  const [page, setPage] = useState(1);
  const [releaseTarget, setReleaseTarget] =
    useState<EmailSuppressionAdminItem | null>(null);

  const listQuery = useQuery({
    queryKey: ['admin-suppressions', page],
    queryFn: () => listAdminSuppressions({ page, pageSize: 20 }),
  });

  const releaseMutation = useMutation({
    mutationFn: (id: string) => releaseAdminSuppression(id),
    onSuccess: () => {
      toast.success('已解除邮箱投递抑制');
      setReleaseTarget(null);
      void queryClient.invalidateQueries({ queryKey: ['admin-suppressions'] });
    },
    onError: (err: Error) => {
      setReleaseTarget(null);
      toast.error(err.message || '解除抑制失败');
    },
  });

  const items = listQuery.data?.list ?? [];

  return (
    <div className="space-y-5">
      <div>
        <h1 className="flex items-center gap-2 text-xl font-semibold text-slate-900 dark:text-slate-100">
          <MailWarning className="h-5 w-5 text-brand-600 dark:text-brand-400" />
          邮件退信抑制名单
        </h1>
        <p className="mt-1 text-xs text-slate-500 dark:text-slate-400">
          仅由邮件服务硬退信检测自动写入，列表邮箱已做隐私脱敏；确认用户邮箱恢复正常收信后可手工解除抑制。
        </p>
      </div>

      {listQuery.isLoading ? (
        <ListSkeleton rows={6} />
      ) : listQuery.isError ? (
        <ErrorState
          message="加载退信抑制名单失败"
          onRetry={() => void listQuery.refetch()}
        />
      ) : items.length === 0 ? (
        <EmptyState
          title="当前无受抑制的邮箱地址"
          description="系统尚无硬退信记录，全部邮箱均处于正常可投递状态。"
        />
      ) : (
        <div className="overflow-hidden rounded-xl border border-slate-200 bg-white dark:border-slate-800 dark:bg-slate-900">
          <div className="overflow-x-auto">
            <table className="w-full text-left text-sm">
              <thead className="border-b border-slate-200 bg-slate-50/70 text-xs text-slate-500 dark:border-slate-800 dark:bg-slate-800/40 dark:text-slate-400">
                <tr>
                  <th className="px-4 py-3 font-medium">记录 ID</th>
                  <th className="px-4 py-3 font-medium">脱敏邮箱</th>
                  <th className="px-4 py-3 font-medium">关联用户</th>
                  <th className="px-4 py-3 font-medium">抑制原因</th>
                  <th className="px-4 py-3 font-medium">溯源 Outbox</th>
                  <th className="px-4 py-3 font-medium">写入时间</th>
                  <th className="px-4 py-3 text-right font-medium">操作</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100 dark:divide-slate-800">
                {items.map((item) => (
                  <tr
                    key={item.id}
                    className="transition hover:bg-slate-50/60 dark:hover:bg-slate-800/30"
                  >
                    <td className="px-4 py-3 font-mono text-xs text-slate-400">
                      #{item.id}
                    </td>
                    <td className="px-4 py-3 font-mono text-xs font-medium text-slate-900 dark:text-slate-100">
                      {item.maskedEmail}
                    </td>
                    <td className="px-4 py-3 text-xs">
                      {item.userId ? (
                        <Link
                          to={`/users/${item.userId}`}
                          className="font-mono text-brand-600 hover:underline dark:text-brand-400"
                        >
                          用户 #{item.userId}
                        </Link>
                      ) : (
                        <span className="text-slate-400">—</span>
                      )}
                    </td>
                    <td className="px-4 py-3">
                      <span className="inline-flex items-center gap-1 rounded-full bg-rose-50 px-2 py-0.5 text-[11px] font-medium text-rose-700 dark:bg-rose-950/60 dark:text-rose-300">
                        <MailCheck className="h-3 w-3" />
                        {SUPPRESSION_REASON_LABELS[item.reason] ?? item.reason}
                      </span>
                    </td>
                    <td className="px-4 py-3 font-mono text-xs text-slate-500">
                      {item.outboxId ? `#${item.outboxId}` : '—'}
                    </td>
                    <td className="px-4 py-3 text-xs text-slate-500">
                      {formatDateTime(item.createdAt)}
                    </td>
                    <td className="px-4 py-3 text-right">
                      <button
                        type="button"
                        onClick={() => setReleaseTarget(item)}
                        className="inline-flex items-center gap-1 rounded-lg border border-emerald-200 px-2.5 py-1 text-xs font-medium text-emerald-700 hover:bg-emerald-50 dark:border-emerald-900/50 dark:text-emerald-300 dark:hover:bg-emerald-950/40"
                      >
                        <Unlock className="h-3 w-3" />
                        解除抑制
                      </button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </div>
      )}

      {listQuery.data && (
        <Pagination
          page={listQuery.data.page}
          pageSize={listQuery.data.pageSize}
          total={listQuery.data.total}
          onChange={setPage}
        />
      )}

      <ConfirmDialog
        open={Boolean(releaseTarget)}
        danger
        title={
          releaseTarget
            ? `确认解除「${releaseTarget.maskedEmail}」投递抑制`
            : ''
        }
        description="解除后系统将恢复向该邮箱投递邮件，请确认该邮箱已恢复可收信（若再次硬退信会重新进入抑制列表）。"
        confirmText="确认解除抑制"
        loading={releaseMutation.isPending}
        onConfirm={() =>
          releaseTarget && releaseMutation.mutate(releaseTarget.id)
        }
        onCancel={() => setReleaseTarget(null)}
      />
    </div>
  );
}
