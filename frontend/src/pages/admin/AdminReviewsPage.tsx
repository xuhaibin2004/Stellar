import { useEffect, useState } from 'react';
import { createPortal } from 'react-dom';
import { Link } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  CheckCircle2,
  ExternalLink,
  X,
  XCircle,
} from 'lucide-react';
import {
  approveReview,
  batchReview,
  getReviewCounts,
  listReviewQueue,
  rejectReview,
} from '@/api/adminReview';
import { BatchResultModal } from '@/components/admin/BatchResultModal';
import { EmptyState } from '@/components/common/EmptyState';
import { ErrorState, ListSkeleton } from '@/components/common/LoadingSkeleton';
import { Pagination } from '@/components/content/Pagination';
import { useAuthStore } from '@/stores/authStore';
import type {
  BatchOperationResponse,
  ReviewQueueItem,
  ReviewTargetType,
} from '@/types/admin';
import { USER_ROLE_META } from '@/utils/adminLabels';
import { formatDateTime } from '@/utils/format';
import { cn } from '@/utils/cn';
import { toast } from 'sonner';

const TABS: { key: ReviewTargetType; label: string }[] = [
  { key: 'POST', label: '待审帖子' },
  { key: 'QUESTION', label: '待审问题' },
  { key: 'ANSWER', label: '待审回答' },
];

type ReviewDialogState =
  | {
      mode: 'single';
      decision: 'APPROVE' | 'REJECT';
      item: ReviewQueueItem;
    }
  | {
      mode: 'batch';
      decision: 'APPROVE' | 'REJECT';
      items: { targetType: ReviewTargetType; targetId: string }[];
    }
  | null;

/** 先审后发审核队列：/admin/reviews（MODERATOR + ADMIN）。 */
export function AdminReviewsPage() {
  const queryClient = useQueryClient();
  const currentUser = useAuthStore((state) => state.user);
  const [activeTab, setActiveTab] = useState<ReviewTargetType>('POST');
  const [page, setPage] = useState(1);
  const [selectedIds, setSelectedIds] = useState<string[]>([]);
  const [dialog, setDialog] = useState<ReviewDialogState>(null);
  const [note, setNote] = useState('');
  const [noteError, setNoteError] = useState('');
  const [batchResult, setBatchResult] =
    useState<BatchOperationResponse | null>(null);

  const counts = useQuery({
    queryKey: ['admin-review-counts'],
    queryFn: getReviewCounts,
  });

  const queue = useQuery({
    queryKey: ['admin-reviews', activeTab, page],
    queryFn: () => listReviewQueue(activeTab, page, 10),
  });

  useEffect(() => {
    setSelectedIds([]);
  }, [activeTab, page]);

  useEffect(() => {
    if (!dialog) return;
    setNote('');
    setNoteError('');
  }, [dialog]);

  const invalidateAll = () => {
    void queryClient.invalidateQueries({ queryKey: ['admin-review-counts'] });
    void queryClient.invalidateQueries({ queryKey: ['admin-reviews'] });
  };

  const singleMutation = useMutation({
    mutationFn: (payload: {
      decision: 'APPROVE' | 'REJECT';
      item: ReviewQueueItem;
      note: string;
    }) =>
      payload.decision === 'APPROVE'
        ? approveReview(
            payload.item.targetType,
            payload.item.targetId,
            payload.note,
          )
        : rejectReview(
            payload.item.targetType,
            payload.item.targetId,
            payload.note,
          ),
    onSuccess: (_, vars) => {
      toast.success(vars.decision === 'APPROVE' ? '已审核通过' : '已驳回内容');
      setDialog(null);
      invalidateAll();
    },
    onError: (err: Error) => toast.error(err.message || '审核操作失败'),
  });

  const batchMutation = useMutation({
    mutationFn: batchReview,
    onSuccess: (res) => {
      setDialog(null);
      setSelectedIds([]);
      setBatchResult(res);
      invalidateAll();
    },
    onError: (err: Error) => toast.error(err.message || '批量审核提交失败'),
  });

  const items = queue.data?.list ?? [];
  const allChecked =
    items.length > 0 && items.every((it) => selectedIds.includes(it.targetId));

  const toggleSelectAll = () => {
    if (allChecked) {
      setSelectedIds([]);
      return;
    }
    setSelectedIds(items.map((it) => it.targetId).slice(0, 50));
  };

  const toggleSelectOne = (targetId: string) => {
    setSelectedIds((prev) => {
      if (prev.includes(targetId)) return prev.filter((id) => id !== targetId);
      if (prev.length >= 50) {
        toast.warning('单次批量审核最多选择 50 项');
        return prev;
      }
      return [...prev, targetId];
    });
  };

  const countOf = (key: ReviewTargetType) => {
    if (!counts.data) return 0;
    if (key === 'POST') return counts.data.post;
    if (key === 'QUESTION') return counts.data.question;
    return counts.data.answer;
  };

  const handleConfirmDialog = (e: React.FormEvent) => {
    e.preventDefault();
    if (!dialog) return;
    const trimmed = note.trim();
    if (dialog.decision === 'REJECT' && !trimmed) {
      setNoteError('驳回原因不能为空（1-255 字符）');
      return;
    }
    if (trimmed.length > 255) {
      setNoteError('备注不能超过 255 个字符');
      return;
    }
    setNoteError('');

    if (dialog.mode === 'single') {
      singleMutation.mutate({
        decision: dialog.decision,
        item: dialog.item,
        note: trimmed,
      });
    } else {
      batchMutation.mutate({
        decision: dialog.decision,
        items: dialog.items,
        note: trimmed || undefined,
      });
    }
  };

  const submitting = singleMutation.isPending || batchMutation.isPending;

  return (
    <div className="space-y-5">
      <div>
        <h1 className="text-xl font-semibold text-slate-900 dark:text-slate-100">
          内容审核队列
        </h1>
        <p className="mt-1 text-xs text-slate-500 dark:text-slate-400">
          按提交时间先到先审；通过可附带审核备注，驳回原因（1–255 字）对作者可见。
        </p>
      </div>

      {/* 队列 Tab */}
      <div className="flex flex-wrap items-center gap-2 border-b border-slate-200 pb-3 dark:border-slate-800">
        {TABS.map((tab) => {
          const count = countOf(tab.key);
          const active = activeTab === tab.key;
          return (
            <button
              key={tab.key}
              type="button"
              onClick={() => {
                setActiveTab(tab.key);
                setPage(1);
              }}
              className={cn(
                'inline-flex items-center gap-2 rounded-lg px-3.5 py-2 text-sm font-medium transition',
                active
                  ? 'bg-brand-600 text-white'
                  : 'bg-white text-slate-600 ring-1 ring-slate-200 hover:bg-slate-50 dark:bg-slate-900 dark:text-slate-300 dark:ring-slate-700 dark:hover:bg-slate-800',
              )}
            >
              <span>{tab.label}</span>
              <span
                className={cn(
                  'rounded-full px-2 py-0.5 text-xs font-semibold',
                  active
                    ? 'bg-white/20 text-white'
                    : 'bg-slate-100 text-slate-700 dark:bg-slate-800 dark:text-slate-300',
                )}
              >
                {count}
              </span>
            </button>
          );
        })}
      </div>

      {/* 批量浮动操作条 */}
      {selectedIds.length > 0 && (
        <div className="sticky top-16 z-20 flex flex-wrap items-center justify-between gap-3 rounded-xl border border-brand-200 bg-brand-50 px-4 py-3 shadow-xs dark:border-brand-900/60 dark:bg-brand-950/50">
          <span className="text-sm font-medium text-brand-900 dark:text-brand-200">
            已选择 {selectedIds.length} 项待审内容
          </span>
          <div className="flex flex-wrap items-center gap-2">
            <button
              type="button"
              onClick={() =>
                setDialog({
                  mode: 'batch',
                  decision: 'APPROVE',
                  items: selectedIds.map((targetId) => ({
                    targetType: activeTab,
                    targetId,
                  })),
                })
              }
              className="inline-flex items-center gap-1 rounded-lg bg-emerald-600 px-3 py-1.5 text-xs font-medium text-white hover:bg-emerald-700"
            >
              <CheckCircle2 className="h-3.5 w-3.5" />
              批量通过
            </button>
            <button
              type="button"
              onClick={() =>
                setDialog({
                  mode: 'batch',
                  decision: 'REJECT',
                  items: selectedIds.map((targetId) => ({
                    targetType: activeTab,
                    targetId,
                  })),
                })
              }
              className="inline-flex items-center gap-1 rounded-lg bg-rose-600 px-3 py-1.5 text-xs font-medium text-white hover:bg-rose-700"
            >
              <XCircle className="h-3.5 w-3.5" />
              批量驳回
            </button>
            <button
              type="button"
              onClick={() => setSelectedIds([])}
              className="rounded-lg border border-slate-300 bg-white px-2.5 py-1.5 text-xs text-slate-600 hover:bg-slate-50 dark:border-slate-700 dark:bg-slate-900 dark:text-slate-300"
            >
              清空
            </button>
          </div>
        </div>
      )}

      {/* 列表主体 */}
      {queue.isLoading ? (
        <ListSkeleton rows={4} />
      ) : queue.isError ? (
        <ErrorState
          message={
            queue.error instanceof Error ? queue.error.message : '加载队列失败'
          }
          onRetry={() => void queue.refetch()}
        />
      ) : items.length === 0 ? (
        <EmptyState
          title="当前队列暂无待审内容"
          description="所有提交内容已审核处理完毕。"
        />
      ) : (
        <div className="overflow-hidden rounded-xl border border-slate-200 bg-white dark:border-slate-800 dark:bg-slate-900">
          <div className="flex items-center justify-between border-b border-slate-100 px-4 py-2.5 text-xs text-slate-500 dark:border-slate-800">
            <label className="inline-flex cursor-pointer items-center gap-2">
              <input
                type="checkbox"
                checked={allChecked}
                onChange={toggleSelectAll}
                className="rounded border-slate-300 text-brand-600"
              />
              全选本页（最多 50 项）
            </label>
            <span>共 {queue.data?.total ?? 0} 条待审</span>
          </div>

          <ul className="divide-y divide-slate-100 dark:divide-slate-800">
            {items.map((item) => {
              const checked = selectedIds.includes(item.targetId);
              const authorRole = item.author?.role;
              const isSelf =
                Boolean(currentUser?.id) &&
                item.author?.id === currentUser?.id;
              const modRestricted =
                currentUser?.role === 'MODERATOR' &&
                authorRole !== null &&
                authorRole !== undefined &&
                authorRole !== 'USER';

              const previewLink =
                item.targetType === 'POST'
                  ? `/posts/${item.targetId}`
                  : item.targetType === 'QUESTION'
                    ? `/questions/${item.targetId}`
                    : null;

              const roleMeta = authorRole ? USER_ROLE_META[authorRole] : null;

              return (
                <li
                  key={`${item.targetType}-${item.targetId}`}
                  className="flex flex-col gap-3 p-4 sm:flex-row sm:items-start sm:justify-between"
                >
                  <div className="flex min-w-0 flex-1 gap-3">
                    <input
                      type="checkbox"
                      checked={checked}
                      onChange={() => toggleSelectOne(item.targetId)}
                      aria-label={`选择审核项 ${item.targetId}`}
                      className="mt-1 rounded border-slate-300 text-brand-600"
                    />
                    <div className="min-w-0 flex-1 space-y-1.5">
                      <div className="flex flex-wrap items-center gap-2">
                        <span className="font-mono text-xs text-slate-400">
                          #{item.targetId}
                        </span>
                        <h3 className="text-sm font-semibold text-slate-900 dark:text-slate-100">
                          {item.title}
                        </h3>
                        {previewLink && (
                          <Link
                            to={previewLink}
                            target="_blank"
                            rel="noreferrer"
                            className="inline-flex items-center gap-0.5 text-xs text-brand-600 hover:underline dark:text-brand-400"
                          >
                            查看原文
                            <ExternalLink className="h-3 w-3" />
                          </Link>
                        )}
                      </div>

                      {item.excerpt && (
                        <p className="line-clamp-2 text-xs leading-relaxed text-slate-600 dark:text-slate-300">
                          {item.excerpt}
                        </p>
                      )}

                      <div className="flex flex-wrap items-center gap-2 text-xs text-slate-500 dark:text-slate-400">
                        <span>
                          作者：{item.author?.nickname ?? '已注销用户'}
                        </span>
                        {roleMeta && (
                          <span
                            className={cn(
                              'rounded-full px-2 py-0.5 text-[11px] font-medium',
                              roleMeta.badgeClass,
                            )}
                          >
                            {roleMeta.label}
                          </span>
                        )}
                        <span>提交于 {formatDateTime(item.createdAt)}</span>
                        {(isSelf || modRestricted) && (
                          <span className="rounded bg-amber-50 px-1.5 py-0.5 text-[11px] text-amber-700 dark:bg-amber-950/50 dark:text-amber-300">
                            {isSelf
                              ? '不可自审'
                              : '版主无权审核管理员/版主内容'}
                          </span>
                        )}
                      </div>
                    </div>
                  </div>

                  <div className="flex shrink-0 items-center gap-2 pl-7 sm:pl-0">
                    <button
                      type="button"
                      disabled={isSelf || modRestricted}
                      onClick={() =>
                        setDialog({
                          mode: 'single',
                          decision: 'APPROVE',
                          item,
                        })
                      }
                      className="inline-flex items-center gap-1 rounded-lg bg-emerald-600 px-3 py-1.5 text-xs font-medium text-white hover:bg-emerald-700 disabled:cursor-not-allowed disabled:opacity-40"
                    >
                      <CheckCircle2 className="h-3.5 w-3.5" />
                      通过
                    </button>
                    <button
                      type="button"
                      disabled={isSelf || modRestricted}
                      onClick={() =>
                        setDialog({
                          mode: 'single',
                          decision: 'REJECT',
                          item,
                        })
                      }
                      className="inline-flex items-center gap-1 rounded-lg border border-rose-300 px-3 py-1.5 text-xs font-medium text-rose-600 hover:bg-rose-50 disabled:cursor-not-allowed disabled:opacity-40 dark:border-rose-800 dark:text-rose-400 dark:hover:bg-rose-950/40"
                    >
                      <XCircle className="h-3.5 w-3.5" />
                      驳回
                    </button>
                  </div>
                </li>
              );
            })}
          </ul>
        </div>
      )}

      {queue.data && (
        <Pagination
          page={queue.data.page}
          pageSize={queue.data.pageSize}
          total={queue.data.total}
          onChange={setPage}
        />
      )}

      {/* 单条 / 批量审核确认弹窗 */}
      {dialog &&
        createPortal(
          <div
            className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/50 p-4 backdrop-blur-xs"
            role="dialog"
            aria-modal="true"
            aria-labelledby="review-dialog-title"
            onClick={() => !submitting && setDialog(null)}
          >
            <form
              onSubmit={handleConfirmDialog}
              className="w-full max-w-md rounded-xl border border-slate-200 bg-white p-6 shadow-xl dark:border-slate-700 dark:bg-slate-900"
              onClick={(e) => e.stopPropagation()}
            >
              <div className="flex items-start justify-between gap-4">
                <h2
                  id="review-dialog-title"
                  className="text-base font-semibold text-slate-900 dark:text-slate-100"
                >
                  {dialog.mode === 'single'
                    ? dialog.decision === 'APPROVE'
                      ? '审核通过确认'
                      : '审核驳回原因'
                    : dialog.decision === 'APPROVE'
                      ? `批量通过（${dialog.items.length} 项）`
                      : `批量驳回（${dialog.items.length} 项）`}
                </h2>
                <button
                  type="button"
                  onClick={() => setDialog(null)}
                  disabled={submitting}
                  aria-label="关闭"
                  className="rounded-lg p-1 text-slate-400 hover:bg-slate-100 dark:hover:bg-slate-800"
                >
                  <X className="h-4 w-4" />
                </button>
              </div>

              {dialog.mode === 'single' && (
                <p className="mt-2 truncate text-xs text-slate-500 dark:text-slate-400">
                  目标：{dialog.item.title}
                </p>
              )}

              <div className="mt-4">
                <label className="mb-1.5 block text-xs font-medium text-slate-600 dark:text-slate-300">
                  {dialog.decision === 'REJECT'
                    ? '驳回原因（必填 1–255 字符，作者可见）'
                    : '审核备注（可选，≤ 255 字符）'}
                </label>
                <textarea
                  rows={3}
                  value={note}
                  onChange={(e) => setNote(e.target.value)}
                  maxLength={255}
                  placeholder={
                    dialog.decision === 'REJECT'
                      ? '请说明具体违规或需修改的点…'
                      : '可留空，默认记录「审核通过」'
                  }
                  className="w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm text-slate-900 outline-none focus:border-brand-500 dark:border-slate-700 dark:bg-slate-800 dark:text-slate-100"
                />
                {noteError && (
                  <p className="mt-1 text-xs text-rose-600 dark:text-rose-400">
                    {noteError}
                  </p>
                )}
              </div>

              <div className="mt-5 flex justify-end gap-2">
                <button
                  type="button"
                  onClick={() => setDialog(null)}
                  disabled={submitting}
                  className="rounded-lg border border-slate-300 px-4 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50 dark:border-slate-600 dark:text-slate-200 dark:hover:bg-slate-800"
                >
                  取消
                </button>
                <button
                  type="submit"
                  disabled={submitting}
                  className={cn(
                    'rounded-lg px-4 py-2 text-sm font-medium text-white disabled:opacity-50',
                    dialog.decision === 'REJECT'
                      ? 'bg-rose-600 hover:bg-rose-700'
                      : 'bg-emerald-600 hover:bg-emerald-700',
                  )}
                >
                  {submitting
                    ? '提交中…'
                    : dialog.decision === 'APPROVE'
                      ? '确认通过'
                      : '确认驳回'}
                </button>
              </div>
            </form>
          </div>,
          document.body,
        )}

      <BatchResultModal
        open={Boolean(batchResult)}
        title="批量审核结果"
        result={batchResult}
        onClose={() => setBatchResult(null)}
      />
    </div>
  );
}
