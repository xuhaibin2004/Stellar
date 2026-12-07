import { useState } from 'react';
import { Link } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Plus, Scale } from 'lucide-react';
import { listMyAppeals, withdrawAppeal } from '@/api/appeal';
import { CreateAppealModal } from '@/components/appeal/CreateAppealModal';
import { ConfirmDialog } from '@/components/common/ConfirmDialog';
import { EmptyState } from '@/components/common/EmptyState';
import { ErrorState, ListSkeleton } from '@/components/common/LoadingSkeleton';
import { Pagination } from '@/components/content/Pagination';
import type {
  AppealItem,
  AppealStatusQuery,
  AppealType,
} from '@/types/appeal';
import { formatDateTime } from '@/utils/format';
import {
  APPEAL_STATUS_META,
  APPEAL_TYPE_LABELS,
  REPORT_TARGET_LABELS,
  RESTORATION_STATUS_LABELS,
} from '@/utils/governanceLabels';
import { cn } from '@/utils/cn';
import { toast } from 'sonner';

const STATUS_FILTERS: { value: AppealStatusQuery; label: string }[] = [
  { value: 'ALL', label: '全部状态' },
  { value: 'PENDING', label: '待受理' },
  { value: 'PROCESSING', label: '审理中' },
  { value: 'APPROVED', label: '已通过' },
  { value: 'REJECTED', label: '已驳回' },
  { value: 'WITHDRAWN', label: '已撤回' },
];

const TYPE_FILTERS: { value: AppealType | ''; label: string }[] = [
  { value: '', label: '全部类型' },
  { value: 'USER_BAN', label: '账号封禁申诉' },
  { value: 'USER_MUTE', label: '账号禁言申诉' },
  { value: 'CONTENT_HIDE', label: '内容隐藏申诉' },
  { value: 'CONTENT_REJECT', label: '审核驳回申诉' },
  { value: 'CONTENT_DELETE', label: '内容删除申诉' },
];

/** 我的申诉列表：/appeals/mine（需登录）。 */
export function MyAppealsPage() {
  const queryClient = useQueryClient();
  const [status, setStatus] = useState<AppealStatusQuery>('ALL');
  const [appealType, setAppealType] = useState<AppealType | ''>('');
  const [page, setPage] = useState(1);
  const [createOpen, setCreateOpen] = useState(false);
  const [pendingWithdraw, setPendingWithdraw] = useState<AppealItem | null>(
    null,
  );

  const appeals = useQuery({
    queryKey: ['my-appeals', status, appealType, page],
    queryFn: () => listMyAppeals({ status, appealType, page, pageSize: 10 }),
  });

  const withdrawMutation = useMutation({
    mutationFn: (id: string) => withdrawAppeal(id),
    onSuccess: (updated) => {
      setPendingWithdraw(null);
      toast.success('申诉已撤回');
      void queryClient.invalidateQueries({ queryKey: ['my-appeals'] });
      void queryClient.invalidateQueries({
        queryKey: ['appeal-detail', updated.id],
      });
    },
  });

  return (
    <div className="mx-auto max-w-4xl">
      <div className="mb-4 flex flex-wrap items-center justify-between gap-3">
        <div className="flex items-center gap-2">
          <Scale className="h-5 w-5 text-brand-600 dark:text-brand-400" />
          <h1 className="text-xl font-semibold text-slate-900 dark:text-slate-100">
            我的申诉
          </h1>
        </div>

        <button
          type="button"
          onClick={() => setCreateOpen(true)}
          className="inline-flex items-center gap-1.5 rounded-lg bg-brand-600 px-3.5 py-2 text-sm font-medium text-white hover:bg-brand-700"
        >
          <Plus className="h-4 w-4" />
          发起申诉
        </button>
      </div>

      {/* 筛选栏 */}
      <div className="mb-4 flex flex-wrap items-center justify-between gap-3 rounded-xl border border-slate-200 bg-white p-3 dark:border-slate-800 dark:bg-slate-900">
        <div className="flex flex-wrap gap-1.5">
          {STATUS_FILTERS.map((opt) => (
            <button
              key={opt.value}
              type="button"
              onClick={() => {
                setStatus(opt.value);
                setPage(1);
              }}
              className={cn(
                'rounded-lg px-3 py-1 text-xs font-medium transition',
                status === opt.value
                  ? 'bg-brand-600 text-white'
                  : 'text-slate-600 hover:bg-slate-100 dark:text-slate-300 dark:hover:bg-slate-800',
              )}
            >
              {opt.label}
            </button>
          ))}
        </div>

        <select
          aria-label="按申诉类型筛选"
          value={appealType}
          onChange={(e) => {
            setAppealType(e.target.value as AppealType | '');
            setPage(1);
          }}
          className="rounded-lg border border-slate-300 bg-white px-3 py-1.5 text-xs outline-none focus:border-brand-500 dark:border-slate-700 dark:bg-slate-800"
        >
          {TYPE_FILTERS.map((opt) => (
            <option key={opt.value || 'ALL'} value={opt.value}>
              {opt.label}
            </option>
          ))}
        </select>
      </div>

      {appeals.isLoading ? (
        <ListSkeleton rows={4} />
      ) : appeals.isError || !appeals.data ? (
        <ErrorState
          message={
            appeals.error instanceof Error
              ? appeals.error.message
              : '申诉列表加载失败'
          }
          onRetry={() => void appeals.refetch()}
        />
      ) : appeals.data.list.length === 0 ? (
        <EmptyState
          icon={<Scale className="h-10 w-10 text-slate-300 dark:text-slate-600" />}
          title="暂无申诉记录"
          description="对账号禁言或内容处置结果有异议时，可点击右上角「发起申诉」。"
        />
      ) : (
        <div className="space-y-3">
          {appeals.data.list.map((item) => {
            const meta = APPEAL_STATUS_META[item.status] ?? {
              label: item.status,
              badgeClass:
                'bg-slate-100 text-slate-600 dark:bg-slate-800 dark:text-slate-300',
            };
            return (
              <div
                key={item.id}
                data-testid={`appeal-item-${item.id}`}
                className="rounded-xl border border-slate-200 bg-white p-5 dark:border-slate-800 dark:bg-slate-900"
              >
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <div className="flex flex-wrap items-center gap-2">
                    <span className="rounded bg-slate-100 px-2 py-0.5 text-xs font-medium text-slate-700 dark:bg-slate-800 dark:text-slate-200">
                      {APPEAL_TYPE_LABELS[item.appealType] ?? item.appealType}
                    </span>
                    <span className="text-xs text-slate-500 dark:text-slate-400">
                      {REPORT_TARGET_LABELS[item.targetType] ?? item.targetType} #{item.targetId}
                    </span>
                  </div>

                  <span
                    className={cn(
                      'rounded-full px-2.5 py-0.5 text-xs font-medium',
                      meta.badgeClass,
                    )}
                  >
                    {meta.label}
                  </span>
                </div>

                {item.targetTitle && (
                  <p className="mt-2 text-sm font-medium text-slate-900 dark:text-slate-100">
                    {item.targetTitle}
                  </p>
                )}

                <p className="mt-1.5 line-clamp-2 text-xs text-slate-600 dark:text-slate-300">
                  申诉理由：{item.reason}
                </p>

                {item.handleNote && (
                  <div className="mt-2.5 rounded-lg bg-slate-50 px-3 py-2 text-xs text-slate-600 dark:bg-slate-800/70 dark:text-slate-300">
                    审理备注：{item.handleNote}
                    {item.restorationStatus && item.restorationStatus !== 'NONE' && (
                      <span className="ml-2 text-slate-500">
                        （{RESTORATION_STATUS_LABELS[item.restorationStatus] ?? item.restorationStatus}）
                      </span>
                    )}
                  </div>
                )}

                <div className="mt-4 flex flex-wrap items-center justify-between gap-3">
                  <div className="flex flex-wrap gap-x-4 text-xs text-slate-400">
                    <span>提交于 {formatDateTime(item.createdAt)}</span>
                    {item.handledAt && (
                      <span>处理于 {formatDateTime(item.handledAt)}</span>
                    )}
                  </div>

                  <div className="flex items-center gap-2">
                    {item.status === 'PENDING' && (
                      <button
                        type="button"
                        onClick={() => setPendingWithdraw(item)}
                        className="rounded-lg border border-rose-200 px-3 py-1 text-xs font-medium text-rose-600 hover:bg-rose-50 dark:border-rose-900/50 dark:text-rose-400 dark:hover:bg-rose-950/40"
                      >
                        撤回申诉
                      </button>
                    )}

                    <Link
                      to={`/appeals/${item.id}`}
                      className="rounded-lg border border-slate-200 px-3 py-1 text-xs font-medium text-slate-700 hover:bg-slate-50 dark:border-slate-700 dark:text-slate-200 dark:hover:bg-slate-800"
                    >
                      查看详情
                    </Link>
                  </div>
                </div>
              </div>
            );
          })}

          <Pagination
            page={appeals.data.page}
            pageSize={appeals.data.pageSize}
            total={appeals.data.total}
            onChange={setPage}
            className="pt-3"
          />
        </div>
      )}

      <CreateAppealModal
        open={createOpen}
        onClose={() => setCreateOpen(false)}
      />

      <ConfirmDialog
        open={Boolean(pendingWithdraw)}
        title="撤回申诉"
        description="撤回后本次申诉工单将结束且不可恢复，确定要撤回吗？"
        confirmText="确认撤回"
        danger
        loading={withdrawMutation.isPending}
        onConfirm={() => {
          if (pendingWithdraw) withdrawMutation.mutate(pendingWithdraw.id);
        }}
        onCancel={() => setPendingWithdraw(null)}
      />
    </div>
  );
}
