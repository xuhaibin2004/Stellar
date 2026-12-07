import { useState } from 'react';
import { createPortal } from 'react-dom';
import { Link, useParams } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ArrowLeft, ExternalLink, Scale, X } from 'lucide-react';
import { getMyAppealDetail, withdrawAppeal } from '@/api/appeal';
import { ConfirmDialog } from '@/components/common/ConfirmDialog';
import { DetailSkeleton, ErrorState } from '@/components/common/LoadingSkeleton';
import { resolveAssetUrl } from '@/utils/asset';
import { formatDateTime } from '@/utils/format';
import {
  APPEAL_STATUS_META,
  APPEAL_TYPE_LABELS,
  REPORT_TARGET_LABELS,
  RESTORATION_STATUS_LABELS,
  resolveGovernanceTargetLink,
} from '@/utils/governanceLabels';
import { cn } from '@/utils/cn';
import { toast } from 'sonner';

/** 申诉详情页：/appeals/:id（需登录）。 */
export function AppealDetailPage() {
  const { id = '' } = useParams();
  const queryClient = useQueryClient();
  const [withdrawOpen, setWithdrawOpen] = useState(false);
  const [previewUrl, setPreviewUrl] = useState<string | null>(null);

  const detail = useQuery({
    queryKey: ['appeal-detail', id],
    queryFn: () => getMyAppealDetail(id),
    enabled: Boolean(id),
  });

  const withdrawMutation = useMutation({
    mutationFn: () => withdrawAppeal(id),
    onSuccess: (updated) => {
      setWithdrawOpen(false);
      toast.success('申诉已撤回');
      queryClient.setQueryData(['appeal-detail', id], (prev) =>
        prev ? { ...prev, ...updated } : prev,
      );
      void queryClient.invalidateQueries({ queryKey: ['my-appeals'] });
    },
  });

  if (detail.isLoading) return <DetailSkeleton />;
  if (detail.isError || !detail.data) {
    return (
      <ErrorState
        message={
          detail.error instanceof Error
            ? detail.error.message
            : '申诉详情不存在或无权查看'
        }
        onRetry={() => void detail.refetch()}
      />
    );
  }

  const appeal = detail.data;
  const meta = APPEAL_STATUS_META[appeal.status] ?? {
    label: appeal.status,
    badgeClass:
      'bg-slate-100 text-slate-600 dark:bg-slate-800 dark:text-slate-300',
  };
  const targetHref =
    appeal.appealType === 'CONTENT_DELETE'
      ? null
      : resolveGovernanceTargetLink(
          appeal.targetType,
          appeal.targetId,
          appeal.contextId,
        );

  return (
    <div className="mx-auto max-w-3xl space-y-5">
      <div className="flex items-center justify-between gap-3">
        <Link
          to="/appeals/mine"
          className="inline-flex items-center gap-1.5 text-sm text-slate-600 hover:text-brand-600 dark:text-slate-300"
        >
          <ArrowLeft className="h-4 w-4" />
          返回我的申诉
        </Link>

        {appeal.status === 'PENDING' && (
          <button
            type="button"
            onClick={() => setWithdrawOpen(true)}
            className="rounded-lg border border-rose-200 px-3.5 py-1.5 text-xs font-medium text-rose-600 hover:bg-rose-50 dark:border-rose-900/50 dark:text-rose-400 dark:hover:bg-rose-950/40"
          >
            撤回申诉
          </button>
        )}
      </div>

      <div className="rounded-xl border border-slate-200 bg-white p-6 dark:border-slate-800 dark:bg-slate-900">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="flex items-center gap-2">
            <Scale className="h-5 w-5 text-brand-600 dark:text-brand-400" />
            <h1 className="text-lg font-semibold text-slate-900 dark:text-slate-100">
              {APPEAL_TYPE_LABELS[appeal.appealType] ?? appeal.appealType}
            </h1>
          </div>

          <span
            className={cn(
              'rounded-full px-3 py-0.5 text-xs font-medium',
              meta.badgeClass,
            )}
          >
            {meta.label}
          </span>
        </div>

        <div className="mt-4 grid gap-3 rounded-lg bg-slate-50 p-4 text-sm dark:bg-slate-800/70">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <span className="text-xs text-slate-500 dark:text-slate-400">
              申诉目标：{REPORT_TARGET_LABELS[appeal.targetType] ?? appeal.targetType} #{appeal.targetId}
            </span>
            {targetHref && (
              <Link
                to={targetHref}
                className="inline-flex items-center gap-1 text-xs text-brand-600 hover:underline dark:text-brand-400"
              >
                查看原对象
                <ExternalLink className="h-3 w-3" />
              </Link>
            )}
          </div>
          {appeal.targetTitle && (
            <div className="font-medium text-slate-900 dark:text-slate-100">
              {appeal.targetTitle}
            </div>
          )}
          <div className="flex flex-wrap gap-x-4 text-xs text-slate-400">
            <span>提交时间：{formatDateTime(appeal.createdAt)}</span>
            {appeal.handledAt && (
              <span>审理时间：{formatDateTime(appeal.handledAt)}</span>
            )}
          </div>
        </div>

        {/* 原处罚 / 驳回原因 */}
        <div className="mt-5">
          <h2 className="text-xs font-semibold uppercase tracking-wide text-slate-500 dark:text-slate-400">
            原处罚 / 审核驳回原因
          </h2>
          <p className="mt-1.5 rounded-lg border border-slate-200 bg-slate-50 px-3.5 py-2.5 text-sm text-slate-700 dark:border-slate-700 dark:bg-slate-800/40 dark:text-slate-200">
            {appeal.originReason ?? '系统未记录具体原因快照'}
          </p>
        </div>

        {/* 申诉理由 */}
        <div className="mt-5">
          <h2 className="text-xs font-semibold uppercase tracking-wide text-slate-500 dark:text-slate-400">
            我的申诉理由
          </h2>
          <p className="mt-1.5 whitespace-pre-wrap text-sm leading-relaxed text-slate-800 dark:text-slate-200">
            {appeal.reason}
          </p>
        </div>

        {/* 证据图 */}
        {appeal.evidenceUrls && appeal.evidenceUrls.length > 0 && (
          <div className="mt-5">
            <h2 className="text-xs font-semibold uppercase tracking-wide text-slate-500 dark:text-slate-400">
              举证截图（点击放大预览）
            </h2>
            <div className="mt-2 grid grid-cols-2 gap-3 sm:grid-cols-3">
              {appeal.evidenceUrls.map((url) => {
                const resolved = resolveAssetUrl(url) ?? url;
                return (
                  <button
                    key={url}
                    type="button"
                    onClick={() => setPreviewUrl(resolved)}
                    className="overflow-hidden rounded-lg border border-slate-200 bg-slate-50 transition hover:opacity-90 dark:border-slate-700 dark:bg-slate-800"
                  >
                    <img
                      src={resolved}
                      alt="申诉举证截图"
                      className="h-32 w-full object-cover"
                    />
                  </button>
                );
              })}
            </div>
          </div>
        )}

        {/* 审理结论与联动恢复状态 */}
        {(appeal.handleNote ||
          (appeal.restorationStatus && appeal.restorationStatus !== 'NONE')) && (
          <div className="mt-6 rounded-xl border border-slate-200 bg-slate-50 p-4 dark:border-slate-700 dark:bg-slate-800/60">
            <h2 className="text-sm font-semibold text-slate-900 dark:text-slate-100">
              审理结果
            </h2>
            {appeal.handleNote && (
              <p className="mt-1.5 text-sm text-slate-700 dark:text-slate-200">
                审理备注：{appeal.handleNote}
              </p>
            )}
            {appeal.restorationStatus && appeal.restorationStatus !== 'NONE' && (
              <p className="mt-1 text-xs text-slate-500 dark:text-slate-400">
                恢复执行状态：
                {RESTORATION_STATUS_LABELS[appeal.restorationStatus] ??
                  appeal.restorationStatus}
              </p>
            )}
          </div>
        )}
      </div>

      <ConfirmDialog
        open={withdrawOpen}
        title="撤回申诉"
        description="确定要撤回该申诉工单吗？撤回后不可再恢复此工单。"
        confirmText="确认撤回"
        danger
        loading={withdrawMutation.isPending}
        onConfirm={() => withdrawMutation.mutate()}
        onCancel={() => setWithdrawOpen(false)}
      />

      {previewUrl &&
        createPortal(
          <div
            className="fixed inset-0 z-50 flex items-center justify-center bg-slate-950/80 p-4"
            role="dialog"
            aria-modal="true"
            onClick={() => setPreviewUrl(null)}
          >
            <button
              type="button"
              onClick={() => setPreviewUrl(null)}
              aria-label="关闭预览"
              className="absolute top-4 right-4 rounded-full bg-white/15 p-2 text-white hover:bg-white/25"
            >
              <X className="h-5 w-5" />
            </button>
            <img
              src={previewUrl}
              alt="举证大图"
              className="max-h-[88vh] max-w-full rounded-lg object-contain"
              onClick={(e) => e.stopPropagation()}
            />
          </div>,
          document.body,
        )}
    </div>
  );
}
