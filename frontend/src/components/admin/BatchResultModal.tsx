import { useEffect, useState } from 'react';
import { createPortal } from 'react-dom';
import { AlertTriangle, CheckCircle2, Layers, X, XCircle } from 'lucide-react';
import type { BatchOperationResponse } from '@/types/admin';
import { BATCH_OUTCOME_META } from '@/utils/adminLabels';
import { REPORT_TARGET_LABELS } from '@/utils/governanceLabels';
import { cn } from '@/utils/cn';

/** 通用批量操作汇总与逐项结果明细弹窗（审核、内容处置、举报批量处理共用）。 */
export function BatchResultModal({
  open,
  title = '批量操作结果',
  result,
  onClose,
}: {
  open: boolean;
  title?: string;
  result: BatchOperationResponse | null;
  onClose: () => void;
}) {
  const [onlyAbnormal, setOnlyAbnormal] = useState(false);

  useEffect(() => {
    if (!open) return;
    setOnlyAbnormal(false);
    const handler = (event: KeyboardEvent) => {
      if (event.key === 'Escape') onClose();
    };
    window.addEventListener('keydown', handler);
    return () => window.removeEventListener('keydown', handler);
  }, [open, onClose]);

  if (!open || !result) return null;

  const visibleItems = onlyAbnormal
    ? result.items.filter(
        (item) => item.outcome !== 'RESOLVED' || !item.success,
      )
    : result.items;

  return createPortal(
    <div
      className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/50 p-4 backdrop-blur-xs"
      role="dialog"
      aria-modal="true"
      aria-labelledby="batch-result-title"
      onClick={onClose}
    >
      <div
        className="flex max-h-[85vh] w-full max-w-2xl flex-col rounded-xl border border-slate-200 bg-white shadow-xl dark:border-slate-700 dark:bg-slate-900"
        onClick={(e) => e.stopPropagation()}
      >
        <div className="flex items-center justify-between border-b border-slate-200 px-5 py-4 dark:border-slate-800">
          <h2
            id="batch-result-title"
            className="text-base font-semibold text-slate-900 dark:text-slate-100"
          >
            {title}
          </h2>
          <button
            type="button"
            onClick={onClose}
            aria-label="关闭"
            className="rounded-lg p-1 text-slate-400 hover:bg-slate-100 hover:text-slate-600 dark:hover:bg-slate-800"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        <div className="grid grid-cols-2 gap-3 border-b border-slate-100 p-5 sm:grid-cols-4 dark:border-slate-800">
          <div className="rounded-lg bg-slate-50 p-3 dark:bg-slate-800/70">
            <p className="flex items-center gap-1 text-xs text-slate-500 dark:text-slate-400">
              <Layers className="h-3.5 w-3.5" />
              总计提交
            </p>
            <p className="mt-1 text-xl font-bold text-slate-900 dark:text-slate-100">
              {result.total}
            </p>
          </div>
          <div className="rounded-lg bg-emerald-50 p-3 dark:bg-emerald-950/40">
            <p className="flex items-center gap-1 text-xs text-emerald-700 dark:text-emerald-300">
              <CheckCircle2 className="h-3.5 w-3.5" />
              处理成功
            </p>
            <p className="mt-1 text-xl font-bold text-emerald-700 dark:text-emerald-300">
              {result.succeeded}
            </p>
          </div>
          <div className="rounded-lg bg-sky-50 p-3 dark:bg-sky-950/40">
            <p className="flex items-center gap-1 text-xs text-sky-700 dark:text-sky-300">
              <AlertTriangle className="h-3.5 w-3.5" />
              自动收敛
            </p>
            <p className="mt-1 text-xl font-bold text-sky-700 dark:text-sky-300">
              {result.converged}
            </p>
          </div>
          <div className="rounded-lg bg-rose-50 p-3 dark:bg-rose-950/40">
            <p className="flex items-center gap-1 text-xs text-rose-700 dark:text-rose-300">
              <XCircle className="h-3.5 w-3.5" />
              失败 / 冲突
            </p>
            <p className="mt-1 text-xl font-bold text-rose-700 dark:text-rose-300">
              {result.failed}
            </p>
          </div>
        </div>

        <div className="flex items-center justify-between px-5 pt-3">
          <span className="text-xs text-slate-500 dark:text-slate-400">
            逐项明细（共 {visibleItems.length} 项）
          </span>
          <label className="inline-flex cursor-pointer items-center gap-1.5 text-xs text-slate-600 dark:text-slate-300">
            <input
              type="checkbox"
              checked={onlyAbnormal}
              onChange={(e) => setOnlyAbnormal(e.target.checked)}
              className="rounded border-slate-300 text-brand-600"
            />
            只看收敛/失败项
          </label>
        </div>

        <div className="min-h-0 flex-1 overflow-y-auto px-5 py-3">
          {visibleItems.length === 0 ? (
            <p className="py-8 text-center text-sm text-slate-400">
              暂无符合条件的条目
            </p>
          ) : (
            <div className="overflow-x-auto rounded-lg border border-slate-200 dark:border-slate-800">
              <table className="w-full text-left text-xs">
                <thead className="bg-slate-50 text-slate-500 dark:bg-slate-800/70 dark:text-slate-400">
                  <tr>
                    <th className="px-3 py-2 font-medium">目标</th>
                    <th className="px-3 py-2 font-medium">状态</th>
                    <th className="px-3 py-2 font-medium">说明</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-100 dark:divide-slate-800">
                  {visibleItems.map((item) => {
                    const meta =
                      BATCH_OUTCOME_META[item.outcome] ??
                      BATCH_OUTCOME_META.FAILED;
                    const typeLabel =
                      item.targetType === 'REPORT'
                        ? '举报工单'
                        : (REPORT_TARGET_LABELS[item.targetType] ??
                          item.targetType);
                    return (
                      <tr key={`${item.targetType}-${item.targetId}`}>
                        <td className="px-3 py-2 font-mono text-slate-700 dark:text-slate-300">
                          {typeLabel} #{item.targetId}
                        </td>
                        <td className="px-3 py-2">
                          <span
                            className={cn(
                              'inline-flex rounded-full px-2 py-0.5 text-[11px] font-medium',
                              meta.badgeClass,
                            )}
                          >
                            {meta.label}
                          </span>
                        </td>
                        <td className="px-3 py-2 text-slate-600 dark:text-slate-300">
                          {item.outcome === 'CONVERGED' &&
                          item.convergedByReportId
                            ? `已由关联工单 #${item.convergedByReportId} 自动收敛`
                            : item.message
                              ? `${item.errorCode ? `[${item.errorCode}] ` : ''}${item.message}`
                              : item.success
                                ? '执行完成'
                                : '处理失败'}
                        </td>
                      </tr>
                    );
                  })}
                </tbody>
              </table>
            </div>
          )}
        </div>

        <div className="flex justify-end border-t border-slate-200 px-5 py-3 dark:border-slate-800">
          <button
            type="button"
            onClick={onClose}
            className="rounded-lg bg-brand-600 px-4 py-1.5 text-sm font-medium text-white hover:bg-brand-700"
          >
            确定
          </button>
        </div>
      </div>
    </div>,
    document.body,
  );
}
