import { useEffect, useState } from 'react';
import { createPortal } from 'react-dom';
import { Link } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  CheckCircle2,
  ExternalLink,
  MessageSquareWarning,
  Trash2,
  X,
  XCircle,
} from 'lucide-react';
import {
  batchResolveAdminReports,
  getAdminReportDetail,
  listAdminReports,
  resolveAdminReport,
} from '@/api/adminReport';
import { deleteAdminMessage } from '@/api/adminContent';
import { BatchResultModal } from '@/components/admin/BatchResultModal';
import { ContentModerationModal } from '@/components/admin/ContentModerationModal';
import { EmptyState } from '@/components/common/EmptyState';
import { ErrorState, ListSkeleton } from '@/components/common/LoadingSkeleton';
import { Pagination } from '@/components/content/Pagination';
import { useAuthStore } from '@/stores/authStore';
import type {
  AdminReportItem,
  AdminReportStatusQuery,
  BatchOperationResponse,
  ReportTargetAction,
} from '@/types/admin';
import type { ReportTargetType } from '@/types/report';
import { USER_ROLE_META } from '@/utils/adminLabels';
import {
  REPORT_REASON_LABELS,
  REPORT_STATUS_META,
  REPORT_TARGET_LABELS,
  resolveGovernanceTargetLink,
} from '@/utils/governanceLabels';
import { formatDateTime } from '@/utils/format';
import { cn } from '@/utils/cn';
import { toast } from 'sonner';

const STATUS_TABS: { value: AdminReportStatusQuery; label: string }[] = [
  { value: 'PENDING', label: '待受理' },
  { value: 'ACCEPTED', label: '已受理' },
  { value: 'REJECTED', label: '已驳回' },
  { value: 'ALL', label: '全部工单' },
];

const TARGET_TYPE_OPTIONS: { value: ReportTargetType | ''; label: string }[] = [
  { value: '', label: '全部目标类型' },
  ...(Object.keys(REPORT_TARGET_LABELS) as ReportTargetType[]).map((key) => ({
    value: key,
    label: REPORT_TARGET_LABELS[key],
  })),
];

function allowedTargetActions(
  targetType: string,
): { value: ReportTargetAction; label: string }[] {
  if (
    targetType === 'POST' ||
    targetType === 'QUESTION' ||
    targetType === 'ANSWER'
  ) {
    return [
      { value: 'NONE', label: '不额外处置目标内容' },
      { value: 'HIDE', label: '同步隐藏目标内容' },
      { value: 'DELETE', label: '同步删除目标内容' },
    ];
  }
  if (
    targetType === 'COMMENT' ||
    targetType === 'ANSWER_COMMENT' ||
    targetType === 'QUESTION_COMMENT' ||
    targetType === 'MESSAGE'
  ) {
    return [
      { value: 'NONE', label: '不额外处置目标' },
      { value: 'DELETE', label: '同步删除目标内容' },
    ];
  }
  return [{ value: 'NONE', label: '不处置目标（用户处罚请往用户管理）' }];
}

/** 举报工单中心：/admin/reports（MODERATOR + ADMIN）。 */
export function AdminReportsPage() {
  const queryClient = useQueryClient();
  const currentUser = useAuthStore((state) => state.user);
  const [status, setStatus] = useState<AdminReportStatusQuery>('PENDING');
  const [targetType, setTargetType] = useState<ReportTargetType | ''>('');
  const [page, setPage] = useState(1);
  const [selectedIds, setSelectedIds] = useState<string[]>([]);

  // 批量栏
  const [batchNote, setBatchNote] = useState('');
  const [batchConverge, setBatchConverge] = useState(true);
  const [batchResult, setBatchResult] =
    useState<BatchOperationResponse | null>(null);

  // 详情抽屉
  const [activeReportId, setActiveReportId] = useState<string | null>(null);
  const [resolveResult, setResolveResult] = useState<'ACCEPTED' | 'REJECTED'>(
    'ACCEPTED',
  );
  const [targetAction, setTargetAction] = useState<ReportTargetAction>('NONE');
  const [convergeSameTarget, setConvergeSameTarget] = useState(true);
  const [resolveNote, setResolveNote] = useState('');
  const [deleteMsgOpen, setDeleteMsgOpen] = useState(false);

  const listQuery = useQuery({
    queryKey: ['admin-reports', status, targetType, page],
    queryFn: () =>
      listAdminReports({ status, targetType, page, pageSize: 10 }),
  });

  const detailQuery = useQuery({
    queryKey: ['admin-report-detail', activeReportId],
    queryFn: () => getAdminReportDetail(activeReportId!),
    enabled: Boolean(activeReportId),
  });

  useEffect(() => {
    setSelectedIds([]);
  }, [status, targetType, page]);

  useEffect(() => {
    if (!activeReportId) return;
    setResolveResult('ACCEPTED');
    setTargetAction('NONE');
    setConvergeSameTarget(true);
    setResolveNote('');
  }, [activeReportId]);

  const invalidateAll = () => {
    void queryClient.invalidateQueries({ queryKey: ['admin-reports'] });
    if (activeReportId) {
      void queryClient.invalidateQueries({
        queryKey: ['admin-report-detail', activeReportId],
      });
    }
  };

  const resolveMutation = useMutation({
    mutationFn: (id: string) =>
      resolveAdminReport(id, {
        result: resolveResult,
        note: resolveNote.trim() || undefined,
        convergeSameTarget,
        targetAction: resolveResult === 'ACCEPTED' ? targetAction : 'NONE',
      }),
    onSuccess: () => {
      toast.success('举报工单已处理');
      invalidateAll();
    },
    onError: (err: Error) => toast.error(err.message || '处理举报失败'),
  });

  const batchMutation = useMutation({
    mutationFn: (result: 'ACCEPTED' | 'REJECTED') =>
      batchResolveAdminReports({
        reportIds: selectedIds,
        result,
        note: batchNote.trim() || undefined,
        convergeSameTarget: batchConverge,
      }),
    onSuccess: (res) => {
      setSelectedIds([]);
      setBatchNote('');
      setBatchResult(res);
      invalidateAll();
    },
    onError: (err: Error) => toast.error(err.message || '批量处理失败'),
  });

  const deleteMsgMutation = useMutation({
    mutationFn: ({ id, reason }: { id: string; reason: string }) =>
      deleteAdminMessage(id, reason),
    onSuccess: () => {
      toast.success('已删除违规私信');
      setDeleteMsgOpen(false);
      invalidateAll();
    },
    onError: (err: Error) => toast.error(err.message || '删除私信失败'),
  });

  const items = listQuery.data?.list ?? [];
  const pendingItems = items.filter((r) => r.status === 'PENDING');
  const allPendingChecked =
    pendingItems.length > 0 &&
    pendingItems.every((r) => selectedIds.includes(r.id));

  const toggleAllPending = () => {
    if (allPendingChecked) {
      setSelectedIds([]);
      return;
    }
    setSelectedIds(pendingItems.map((r) => r.id).slice(0, 50));
  };

  const toggleOne = (id: string) => {
    setSelectedIds((prev) => {
      if (prev.includes(id)) return prev.filter((x) => x !== id);
      if (prev.length >= 50) {
        toast.warning('单次批量处理最多 50 条工单');
        return prev;
      }
      return [...prev, id];
    });
  };

  const activeDetail: AdminReportItem | undefined =
    detailQuery.data ?? items.find((i) => i.id === activeReportId);

  const detailActionOptions = activeDetail
    ? allowedTargetActions(activeDetail.targetType)
    : [];
  const modRestricted = Boolean(
    activeDetail &&
      currentUser?.role === 'MODERATOR' &&
      activeDetail.targetAuthor?.role &&
      activeDetail.targetAuthor.role !== 'USER',
  );

  return (
    <div className="space-y-5">
      <div>
        <h1 className="text-xl font-semibold text-slate-900 dark:text-slate-100">
          举报工单中心
        </h1>
        <p className="mt-1 text-xs text-slate-500 dark:text-slate-400">
          按提交时间先到先审；支持受理并联动隐藏/删除目标、同目标自动收敛以及违规私信处置。
        </p>
      </div>

      {/* 筛选栏 */}
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex flex-wrap gap-1.5">
          {STATUS_TABS.map((tab) => (
            <button
              key={tab.value}
              type="button"
              onClick={() => {
                setStatus(tab.value);
                setPage(1);
              }}
              className={cn(
                'rounded-lg px-3 py-1.5 text-sm font-medium transition',
                status === tab.value
                  ? 'bg-brand-600 text-white'
                  : 'bg-white text-slate-600 ring-1 ring-slate-200 hover:bg-slate-50 dark:bg-slate-900 dark:text-slate-300 dark:ring-slate-700',
              )}
            >
              {tab.label}
            </button>
          ))}
        </div>

        <select
          aria-label="举报目标类型筛选"
          value={targetType}
          onChange={(e) => {
            setTargetType(e.target.value as ReportTargetType | '');
            setPage(1);
          }}
          className="rounded-lg border border-slate-300 bg-white px-3 py-1.5 text-sm outline-none focus:border-brand-500 dark:border-slate-700 dark:bg-slate-900 dark:text-slate-200"
        >
          {TARGET_TYPE_OPTIONS.map((opt) => (
            <option key={opt.value || 'ALL'} value={opt.value}>
              {opt.label}
            </option>
          ))}
        </select>
      </div>

      {/* 批量操作条 */}
      {selectedIds.length > 0 && (
        <div className="flex flex-wrap items-center gap-3 rounded-xl border border-brand-200 bg-brand-50 px-4 py-3 dark:border-brand-900/60 dark:bg-brand-950/40">
          <span className="text-sm font-medium text-brand-900 dark:text-brand-200">
            已选 {selectedIds.length} 条待处理工单
          </span>
          <input
            type="text"
            value={batchNote}
            onChange={(e) => setBatchNote(e.target.value)}
            maxLength={500}
            placeholder="可选统一处理备注（≤500字）"
            className="w-52 rounded-lg border border-slate-300 bg-white px-2.5 py-1.5 text-xs outline-none dark:border-slate-700 dark:bg-slate-900"
          />
          <label className="inline-flex cursor-pointer items-center gap-1.5 text-xs text-slate-700 dark:text-slate-300">
            <input
              type="checkbox"
              checked={batchConverge}
              onChange={(e) => setBatchConverge(e.target.checked)}
              className="rounded border-slate-300 text-brand-600"
            />
            自动收敛同目标其余待审举报
          </label>
          <div className="ml-auto flex gap-2">
            <button
              type="button"
              disabled={batchMutation.isPending}
              onClick={() => batchMutation.mutate('ACCEPTED')}
              className="inline-flex items-center gap-1 rounded-lg bg-emerald-600 px-3 py-1.5 text-xs font-medium text-white hover:bg-emerald-700 disabled:opacity-50"
            >
              <CheckCircle2 className="h-3.5 w-3.5" />
              批量受理
            </button>
            <button
              type="button"
              disabled={batchMutation.isPending}
              onClick={() => batchMutation.mutate('REJECTED')}
              className="inline-flex items-center gap-1 rounded-lg bg-slate-600 px-3 py-1.5 text-xs font-medium text-white hover:bg-slate-700 disabled:opacity-50"
            >
              <XCircle className="h-3.5 w-3.5" />
              批量驳回
            </button>
          </div>
        </div>
      )}

      {/* 列表 */}
      {listQuery.isLoading ? (
        <ListSkeleton rows={5} />
      ) : listQuery.isError ? (
        <ErrorState
          message={
            listQuery.error instanceof Error
              ? listQuery.error.message
              : '举报队列加载失败'
          }
          onRetry={() => void listQuery.refetch()}
        />
      ) : items.length === 0 ? (
        <EmptyState
          title="暂无举报工单"
          description="当前筛选条件下没有待处理或历史举报。"
        />
      ) : (
        <div className="overflow-hidden rounded-xl border border-slate-200 bg-white dark:border-slate-800 dark:bg-slate-900">
          {pendingItems.length > 0 && (
            <div className="flex items-center justify-between border-b border-slate-100 px-4 py-2.5 text-xs text-slate-500 dark:border-slate-800">
              <label className="inline-flex cursor-pointer items-center gap-2">
                <input
                  type="checkbox"
                  checked={allPendingChecked}
                  onChange={toggleAllPending}
                  className="rounded border-slate-300 text-brand-600"
                />
                全选本页待受理工单
              </label>
              <span>共 {listQuery.data?.total ?? 0} 条工单</span>
            </div>
          )}

          <ul className="divide-y divide-slate-100 dark:divide-slate-800">
            {items.map((item) => {
              const statusMeta =
                REPORT_STATUS_META[item.status] ?? REPORT_STATUS_META.PENDING;
              const isPending = item.status === 'PENDING';
              return (
                <li
                  key={item.id}
                  className="flex flex-col gap-3 p-4 sm:flex-row sm:items-center sm:justify-between"
                >
                  <div className="flex min-w-0 flex-1 gap-3">
                    {isPending ? (
                      <input
                        type="checkbox"
                        checked={selectedIds.includes(item.id)}
                        onChange={() => toggleOne(item.id)}
                        aria-label={`选择举报 ${item.id}`}
                        className="mt-1 rounded border-slate-300 text-brand-600"
                      />
                    ) : (
                      <span className="mt-1 h-4 w-4 shrink-0" />
                    )}

                    <div className="min-w-0 flex-1 space-y-1">
                      <div className="flex flex-wrap items-center gap-2">
                        <span
                          className={cn(
                            'rounded-full px-2 py-0.5 text-[11px] font-medium',
                            statusMeta.badgeClass,
                          )}
                        >
                          {statusMeta.label}
                        </span>
                        <span className="rounded bg-slate-100 px-2 py-0.5 text-[11px] font-medium text-slate-700 dark:bg-slate-800 dark:text-slate-300">
                          {REPORT_TARGET_LABELS[item.targetType] ??
                            item.targetType}{' '}
                          #{item.targetId}
                        </span>
                        <span className="text-xs font-medium text-rose-600 dark:text-rose-400">
                          {REPORT_REASON_LABELS[item.reason] ?? item.reason}
                        </span>
                      </div>

                      <p className="truncate text-sm font-medium text-slate-900 dark:text-slate-100">
                        {item.targetTitle ?? '（暂无内容快照）'}
                      </p>

                      <div className="flex flex-wrap items-center gap-x-3 gap-y-1 text-xs text-slate-500 dark:text-slate-400">
                        <span>工单 #{item.id}</span>
                        <span>
                          举报人：{item.reporter?.nickname ?? '未知用户'}
                        </span>
                        {item.targetAuthor && (
                          <span>
                            被举报人：{item.targetAuthor.nickname ?? '已注销'}
                          </span>
                        )}
                        <span>提交于 {formatDateTime(item.createdAt)}</span>
                      </div>
                    </div>
                  </div>

                  <button
                    type="button"
                    onClick={() => setActiveReportId(item.id)}
                    className="shrink-0 rounded-lg border border-slate-300 px-3 py-1.5 text-xs font-medium text-slate-700 hover:bg-slate-50 dark:border-slate-700 dark:text-slate-200 dark:hover:bg-slate-800"
                  >
                    {isPending ? '详情 / 处理' : '查看详情'}
                  </button>
                </li>
              );
            })}
          </ul>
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

      {/* 举报详情与处理抽屉 */}
      {activeReportId &&
        createPortal(
          <div
            className="fixed inset-0 z-50 flex justify-end bg-slate-900/40 backdrop-blur-xs"
            role="dialog"
            aria-modal="true"
            aria-label="举报工单详情"
            onClick={() => setActiveReportId(null)}
          >
            <div
              className="flex h-full w-full max-w-lg flex-col bg-white shadow-2xl dark:bg-slate-900"
              onClick={(e) => e.stopPropagation()}
            >
              <div className="flex items-center justify-between border-b border-slate-200 px-5 py-4 dark:border-slate-800">
                <h2 className="text-base font-semibold text-slate-900 dark:text-slate-100">
                  举报工单详情 #{activeReportId}
                </h2>
                <button
                  type="button"
                  onClick={() => setActiveReportId(null)}
                  aria-label="关闭详情"
                  className="rounded-lg p-1 text-slate-400 hover:bg-slate-100 dark:hover:bg-slate-800"
                >
                  <X className="h-4 w-4" />
                </button>
              </div>

              <div className="min-h-0 flex-1 space-y-5 overflow-y-auto p-5 text-sm">
                {detailQuery.isLoading && !activeDetail ? (
                  <ListSkeleton rows={3} />
                ) : !activeDetail ? (
                  <p className="text-slate-400">工单信息不存在</p>
                ) : (
                  <>
                    <div className="space-y-2 rounded-xl border border-slate-200 p-4 dark:border-slate-800">
                      <div className="flex flex-wrap items-center justify-between gap-2">
                        <span className="text-xs font-medium text-slate-500">
                          被举报目标
                        </span>
                        {(() => {
                          const targetLink = resolveGovernanceTargetLink(
                            activeDetail.targetType,
                            activeDetail.targetId,
                            activeDetail.contextId,
                          );
                          return targetLink ? (
                            <Link
                              to={targetLink}
                              target="_blank"
                              rel="noreferrer"
                              className="inline-flex items-center gap-1 text-xs font-medium text-brand-600 hover:underline dark:text-brand-400"
                            >
                              新窗口查看原文
                              <ExternalLink className="h-3 w-3" />
                            </Link>
                          ) : null;
                        })()}
                      </div>
                      <p className="font-medium text-slate-900 dark:text-slate-100">
                        {REPORT_TARGET_LABELS[activeDetail.targetType] ??
                          activeDetail.targetType}{' '}
                        #{activeDetail.targetId}
                      </p>
                      <p className="rounded-lg bg-slate-50 p-3 text-xs leading-relaxed text-slate-700 dark:bg-slate-800/70 dark:text-slate-300">
                        {activeDetail.targetTitle ?? '（暂无目标摘要快照）'}
                      </p>
                      {activeDetail.targetAuthor && (
                        <div className="flex items-center gap-2 text-xs text-slate-500">
                          <span>
                            目标作者：
                            {activeDetail.targetAuthor.nickname ?? '已注销'}
                          </span>
                          {activeDetail.targetAuthor.role && (
                            <span
                              className={cn(
                                'rounded-full px-2 py-0.5 text-[11px] font-medium',
                                USER_ROLE_META[activeDetail.targetAuthor.role]
                                  .badgeClass,
                              )}
                            >
                              {
                                USER_ROLE_META[activeDetail.targetAuthor.role]
                                  .label
                              }
                            </span>
                          )}
                        </div>
                      )}
                    </div>

                    {/* 私信专项操作 */}
                    {activeDetail.targetType === 'MESSAGE' && (
                      <div className="flex items-center justify-between gap-3 rounded-xl border border-rose-200 bg-rose-50/70 p-3.5 dark:border-rose-900/50 dark:bg-rose-950/30">
                        <div className="text-xs text-rose-800 dark:text-rose-300">
                          <p className="flex items-center gap-1 font-semibold">
                            <MessageSquareWarning className="h-3.5 w-3.5" />
                            私信隐私边界
                          </p>
                          <p className="mt-0.5">
                            管理员仅通过此快照处置被举报的违规私信，不调阅完整会话。
                          </p>
                        </div>
                        <button
                          type="button"
                          onClick={() => setDeleteMsgOpen(true)}
                          className="inline-flex shrink-0 items-center gap-1 rounded-lg bg-rose-600 px-3 py-1.5 text-xs font-medium text-white hover:bg-rose-700"
                        >
                          <Trash2 className="h-3.5 w-3.5" />
                          删除该违规私信
                        </button>
                      </div>
                    )}

                    {/* 举报理由与说明 */}
                    <div className="space-y-1.5 text-xs">
                      <p>
                        <span className="text-slate-400">举报原因：</span>
                        <span className="font-medium text-slate-800 dark:text-slate-200">
                          {REPORT_REASON_LABELS[activeDetail.reason] ??
                            activeDetail.reason}
                        </span>
                      </p>
                      <p>
                        <span className="text-slate-400">补充说明：</span>
                        <span className="text-slate-700 dark:text-slate-300">
                          {activeDetail.description || '无'}
                        </span>
                      </p>
                      <p>
                        <span className="text-slate-400">举报人：</span>
                        <span>
                          {activeDetail.reporter?.nickname ?? '未知'}（#
                          {activeDetail.reporter?.id ?? '--'}）
                        </span>
                      </p>
                      <p>
                        <span className="text-slate-400">提交时间：</span>
                        <span>{formatDateTime(activeDetail.createdAt)}</span>
                      </p>
                    </div>

                    {/* 处理结果区 */}
                    {activeDetail.status === 'PENDING' ? (
                      <div className="space-y-4 border-t border-slate-200 pt-4 dark:border-slate-800">
                        <h3 className="text-sm font-semibold text-slate-900 dark:text-slate-100">
                          工单处理决定
                        </h3>

                        {modRestricted && (
                          <p className="rounded-lg bg-amber-50 p-2.5 text-xs text-amber-800 dark:bg-amber-950/40 dark:text-amber-300">
                            提示：版主无权处置版主/管理员作者的内容，如需处置请联系管理员。
                          </p>
                        )}

                        <div className="flex gap-2">
                          {(['ACCEPTED', 'REJECTED'] as const).map((val) => (
                            <button
                              key={val}
                              type="button"
                              onClick={() => setResolveResult(val)}
                              className={cn(
                                'flex-1 rounded-lg border px-3 py-2 text-xs font-medium transition',
                                resolveResult === val
                                  ? val === 'ACCEPTED'
                                    ? 'border-emerald-500 bg-emerald-50 text-emerald-700 dark:bg-emerald-950/50 dark:text-emerald-300'
                                    : 'border-slate-500 bg-slate-100 text-slate-800 dark:bg-slate-800 dark:text-slate-100'
                                  : 'border-slate-200 text-slate-600 dark:border-slate-700 dark:text-slate-300',
                              )}
                            >
                              {val === 'ACCEPTED' ? '受理举报' : '驳回举报'}
                            </button>
                          ))}
                        </div>

                        {resolveResult === 'ACCEPTED' && (
                          <div>
                            <label className="mb-1.5 block text-xs font-medium text-slate-600 dark:text-slate-300">
                              同时处置目标内容
                            </label>
                            <select
                              aria-label="同时处置目标内容"
                              value={targetAction}
                              onChange={(e) =>
                                setTargetAction(
                                  e.target.value as ReportTargetAction,
                                )
                              }
                              className="w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-xs outline-none focus:border-brand-500 dark:border-slate-700 dark:bg-slate-800"
                            >
                              {detailActionOptions.map((opt) => (
                                <option key={opt.value} value={opt.value}>
                                  {opt.label}
                                </option>
                              ))}
                            </select>
                          </div>
                        )}

                        <label className="flex cursor-pointer items-center gap-2 text-xs text-slate-700 dark:text-slate-300">
                          <input
                            type="checkbox"
                            checked={convergeSameTarget}
                            onChange={(e) =>
                              setConvergeSameTarget(e.target.checked)
                            }
                            className="rounded border-slate-300 text-brand-600"
                          />
                          自动收敛同目标其余待处理举报
                        </label>

                        <div>
                          <label className="mb-1.5 block text-xs font-medium text-slate-600 dark:text-slate-300">
                            处理备注（可选，≤ 500 字符）
                          </label>
                          <textarea
                            rows={3}
                            value={resolveNote}
                            onChange={(e) => setResolveNote(e.target.value)}
                            maxLength={500}
                            placeholder="填写处置说明…"
                            className="w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-xs outline-none focus:border-brand-500 dark:border-slate-700 dark:bg-slate-800"
                          />
                        </div>

                        <button
                          type="button"
                          disabled={resolveMutation.isPending || modRestricted}
                          onClick={() => resolveMutation.mutate(activeDetail.id)}
                          className="w-full rounded-lg bg-brand-600 py-2 text-sm font-medium text-white hover:bg-brand-700 disabled:cursor-not-allowed disabled:opacity-50"
                        >
                          {resolveMutation.isPending
                            ? '提交中…'
                            : '提交处理决定'}
                        </button>
                      </div>
                    ) : (
                      <div className="space-y-1.5 border-t border-slate-200 pt-4 text-xs dark:border-slate-800">
                        <p className="font-semibold text-slate-900 dark:text-slate-100">
                          已处理结论
                        </p>
                        <p>
                          处理状态：
                          {(
                            REPORT_STATUS_META[activeDetail.status] ??
                            REPORT_STATUS_META.PENDING
                          ).label}
                        </p>
                        <p>
                          处理人：
                          {activeDetail.handledBy?.nickname ?? '系统/未知'}
                        </p>
                        <p>
                          处理时间：{formatDateTime(activeDetail.handledAt)}
                        </p>
                        <p>处理备注：{activeDetail.handleNote || '无'}</p>
                      </div>
                    )}
                  </>
                )}
              </div>
            </div>
          </div>,
          document.body,
        )}

      <ContentModerationModal
        open={deleteMsgOpen}
        title="删除违规私信"
        description="将对该条违规私信执行软删除（双方会话中展示「该消息已被删除」），并记入治理审计。"
        danger
        confirmText="确认删除"
        loading={deleteMsgMutation.isPending}
        onConfirm={(reason) => {
          if (!activeDetail) return;
          deleteMsgMutation.mutate({ id: activeDetail.targetId, reason });
        }}
        onCancel={() => setDeleteMsgOpen(false)}
      />

      <BatchResultModal
        open={Boolean(batchResult)}
        title="批量处理举报结果"
        result={batchResult}
        onClose={() => setBatchResult(null)}
      />
    </div>
  );
}
