import { useEffect, useState } from 'react';
import { createPortal } from 'react-dom';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { AlertCircle, Flag, X } from 'lucide-react';
import { createReport } from '@/api/report';
import { type ApiError, ErrorCode, type Id } from '@/types/api';
import type { ReportReason, ReportTargetType } from '@/types/report';
import {
  REPORT_REASON_OPTIONS,
  REPORT_TARGET_LABELS,
} from '@/utils/governanceLabels';
import { cn } from '@/utils/cn';
import { toast } from 'sonner';

export interface ReportModalProps {
  open: boolean;
  targetType: ReportTargetType;
  targetId: Id;
  targetLabel?: string;
  onClose: () => void;
}

/** 通用内容与用户举报弹窗（支持 8 类举报目标与 6 项违规原因）。 */
export function ReportModal({
  open,
  targetType,
  targetId,
  targetLabel,
  onClose,
}: ReportModalProps) {
  const queryClient = useQueryClient();
  const [reason, setReason] = useState<ReportReason>('SPAM');
  const [description, setDescription] = useState('');
  const [inlineError, setInlineError] = useState<string | null>(null);

  useEffect(() => {
    if (!open) return;
    setReason('SPAM');
    setDescription('');
    setInlineError(null);
  }, [open, targetType, targetId]);

  const mutation = useMutation({
    mutationFn: () =>
      createReport({
        targetType,
        targetId,
        reason,
        description: description.trim() || undefined,
      }),
    onSuccess: () => {
      toast.success('举报已提交，感谢你维护社区秩序');
      void queryClient.invalidateQueries({ queryKey: ['my-reports'] });
      onClose();
    },
    onError: (error: ApiError) => {
      if (error.code === ErrorCode.DUPLICATE_REPORT) {
        setInlineError('你已举报过该内容，请等待管理员处理');
        return;
      }
      setInlineError(error.message || '举报提交失败');
    },
  });

  if (!open) return null;

  return createPortal(
    <div
      className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/50 p-4 backdrop-blur-xs"
      role="dialog"
      aria-modal="true"
      aria-labelledby="report-modal-title"
      onClick={() => !mutation.isPending && onClose()}
    >
      <div
        className="w-full max-w-lg rounded-xl border border-slate-200 bg-white p-6 shadow-xl dark:border-slate-700 dark:bg-slate-900"
        onClick={(e) => e.stopPropagation()}
      >
        <div className="flex items-start justify-between gap-4">
          <div className="flex items-center gap-2 text-rose-600 dark:text-rose-400">
            <Flag className="h-5 w-5" />
            <h2
              id="report-modal-title"
              className="text-base font-semibold text-slate-900 dark:text-slate-100"
            >
              举报{REPORT_TARGET_LABELS[targetType] ?? '内容'}
            </h2>
          </div>
          <button
            type="button"
            onClick={onClose}
            disabled={mutation.isPending}
            aria-label="关闭"
            className="rounded-lg p-1 text-slate-400 hover:bg-slate-100 dark:hover:bg-slate-800"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        {targetLabel && (
          <p className="mt-2 truncate rounded-lg bg-slate-50 px-3 py-2 text-xs text-slate-600 dark:bg-slate-800 dark:text-slate-300">
            举报对象：{targetLabel}
          </p>
        )}

        {inlineError && (
          <div
            role="alert"
            className="mt-3 flex items-start gap-2 rounded-lg border border-rose-200 bg-rose-50 p-3 text-xs text-rose-700 dark:border-rose-900/50 dark:bg-rose-950/30 dark:text-rose-300"
          >
            <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" />
            <span>{inlineError}</span>
          </div>
        )}

        <div className="mt-4 space-y-2">
          <div className="text-xs font-medium text-slate-700 dark:text-slate-200">
            请选择违规原因
          </div>
          <div className="grid gap-2 sm:grid-cols-2">
            {REPORT_REASON_OPTIONS.map((opt) => (
              <label
                key={opt.value}
                className={cn(
                  'flex cursor-pointer items-start gap-2 rounded-lg border p-2.5 text-left transition',
                  reason === opt.value
                    ? 'border-brand-500 bg-brand-50/50 dark:border-brand-500 dark:bg-brand-950/30'
                    : 'border-slate-200 hover:bg-slate-50 dark:border-slate-700 dark:hover:bg-slate-800/60',
                )}
              >
                <input
                  type="radio"
                  name="report-reason"
                  value={opt.value}
                  checked={reason === opt.value}
                  onChange={() => setReason(opt.value)}
                  className="mt-0.5 text-brand-600 focus:ring-brand-500"
                />
                <div className="min-w-0">
                  <div className="text-xs font-medium text-slate-900 dark:text-slate-100">
                    {opt.label}
                  </div>
                  <div className="mt-0.5 text-[11px] text-slate-500 dark:text-slate-400">
                    {opt.description}
                  </div>
                </div>
              </label>
            ))}
          </div>
        </div>

        <div className="mt-4">
          <div className="flex items-center justify-between text-xs text-slate-600 dark:text-slate-300">
            <label htmlFor="report-desc" className="font-medium">
              补充说明（可选）
            </label>
            <span className="text-slate-400">{description.length} / 500</span>
          </div>
          <textarea
            id="report-desc"
            value={description}
            onChange={(e) => setDescription(e.target.value)}
            maxLength={500}
            rows={3}
            placeholder="请简要说明具体违规细节，帮助审核人员更快核实…"
            className="mt-1.5 w-full resize-none rounded-lg border border-slate-300 px-3 py-2 text-sm outline-none focus:border-brand-500 dark:border-slate-600 dark:bg-slate-800"
          />
        </div>

        <div className="mt-5 flex justify-end gap-3">
          <button
            type="button"
            onClick={onClose}
            disabled={mutation.isPending}
            className="rounded-lg border border-slate-300 px-4 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50 dark:border-slate-600 dark:text-slate-200 dark:hover:bg-slate-800"
          >
            取消
          </button>
          <button
            type="button"
            onClick={() => {
              setInlineError(null);
              mutation.mutate();
            }}
            disabled={mutation.isPending}
            className="rounded-lg bg-rose-600 px-4 py-2 text-sm font-medium text-white hover:bg-rose-700 disabled:opacity-50"
          >
            {mutation.isPending ? '提交中…' : '提交举报'}
          </button>
        </div>
      </div>
    </div>,
    document.body,
  );
}
