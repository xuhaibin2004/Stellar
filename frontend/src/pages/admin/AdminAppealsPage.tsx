import { useEffect, useState } from 'react';
import { createPortal } from 'react-dom';
import { Link } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  AlertTriangle,
  ExternalLink,
  Image as ImageIcon,
  ShieldAlert,
  X,
} from 'lucide-react';
import {
  getAdminAppealCounts,
  getAdminAppealDetail,
  listAdminAppeals,
  resolveAdminAppeal,
} from '@/api/adminAppeal';
import { EmptyState } from '@/components/common/EmptyState';
import { ErrorState, ListSkeleton } from '@/components/common/LoadingSkeleton';
import { Pagination } from '@/components/content/Pagination';
import { useAuthStore } from '@/stores/authStore';
import type { AppealStatusQuery, AppealType } from '@/types/appeal';
import { resolveAssetUrl } from '@/utils/asset';
import {
  APPEAL_STATUS_META,
  APPEAL_TYPE_LABELS,
  REPORT_TARGET_LABELS,
  RESTORATION_STATUS_LABELS,
  resolveGovernanceTargetLink,
} from '@/utils/governanceLabels';
import { formatDateTime } from '@/utils/format';
import { cn } from '@/utils/cn';
import { toast } from 'sonner';

const APPEAL_TYPES: AppealType[] = [
  'USER_BAN',
  'USER_MUTE',
  'CONTENT_HIDE',
  'CONTENT_REJECT',
  'CONTENT_DELETE',
];

const STATUS_OPTIONS: { value: AppealStatusQuery; label: string }[] = [
  { value: 'PENDING', label: '待受理' },
  { value: 'PROCESSING', label: '审理中' },
  { value: 'APPROVED', label: '已通过' },
  { value: 'REJECTED', label: '已驳回' },
  { value: 'WITHDRAWN', label: '已撤回' },
  { value: 'ALL', label: '全部状态' },
];

/** 后台申诉审理中心：/admin/appeals（MODERATOR + ADMIN；USER_BAN 仅 ADMIN 可审）。 */
export function AdminAppealsPage() {
  const queryClient = useQueryClient();
  const currentUser = useAuthStore((state) => state.user);
  const [status, setStatus] = useState<AppealStatusQuery>('PENDING');
  const [appealType, setAppealType] = useState<AppealType | ''>('');
  const [applicantIdInput, setApplicantIdInput] = useState('');
  const [applicantId, setApplicantId] = useState('');
  const [page, setPage] = useState(1);

  const [activeAppealId, setActiveAppealId] = useState<string | null>(null);
  const [decision, setDecision] = useState<'APPROVE' | 'REJECT'>('APPROVE');
  const [handleNote, setHandleNote] = useState('');
  const [noteError, setNoteError] = useState('');
  const [lightboxUrl, setLightboxUrl] = useState<string | null>(null);

  const counts = useQuery({
    queryKey: ['admin-appeal-counts'],
    queryFn: getAdminAppealCounts,
  });

  const appeals = useQuery({
    queryKey: ['admin-appeals', status, appealType, applicantId, page],
    queryFn: () =>
      listAdminAppeals({
        status,
        appealType,
        applicantId,
        page,
        pageSize: 10,
      }),
  });

  const detail = useQuery({
    queryKey: ['admin-appeal-detail', activeAppealId],
    queryFn: () => getAdminAppealDetail(activeAppealId!),
    enabled: Boolean(activeAppealId),
  });

  useEffect(() => {
    if (!activeAppealId) return;
    setDecision('APPROVE');
    setHandleNote('');
    setNoteError('');
  }, [activeAppealId]);

  const invalidateAll = () => {
    void queryClient.invalidateQueries({ queryKey: ['admin-appeal-counts'] });
    void queryClient.invalidateQueries({ queryKey: ['admin-appeals'] });
    if (activeAppealId) {
      void queryClient.invalidateQueries({
        queryKey: ['admin-appeal-detail', activeAppealId],
      });
    }
  };

  const resolveMutation = useMutation({
    mutationFn: (id: string) =>
      resolveAdminAppeal(id, {
        decision,
        handleNote: handleNote.trim() || undefined,
      }),
    onSuccess: (updated) => {
      const restLabel = updated.restorationStatus
        ? (RESTORATION_STATUS_LABELS[updated.restorationStatus] ??
          updated.restorationStatus)
        : '';
      toast.success(
        updated.status === 'APPROVED'
          ? `申诉已通过${restLabel ? `（${restLabel}）` : ''}`
          : '已驳回申诉',
      );
      invalidateAll();
    },
    onError: (err: Error) => toast.error(err.message || '审理提交失败'),
  });

  const activeDetail = detail.data;
  const isModerator = currentUser?.role === 'MODERATOR';
  const banRestricted = Boolean(
    activeDetail && activeDetail.appealType === 'USER_BAN' && isModerator,
  );
  const selfAppealRestricted = Boolean(
    activeDetail &&
      currentUser?.id &&
      activeDetail.applicant?.id === currentUser.id,
  );
  const sameOperatorRestricted = Boolean(
    activeDetail &&
      isModerator &&
      activeDetail.originLog?.operatorId &&
      activeDetail.originLog.operatorId === currentUser?.id,
  );
  const resolveBlocked =
    banRestricted || selfAppealRestricted || sameOperatorRestricted;

  const canResolveStatus = Boolean(
    activeDetail &&
      (activeDetail.status === 'PENDING' ||
        activeDetail.status === 'PROCESSING'),
  );

  const handleSubmitResolve = (e: React.FormEvent) => {
    e.preventDefault();
    if (!activeDetail || resolveBlocked) return;
    const trimmed = handleNote.trim();
    if (decision === 'REJECT' && !trimmed) {
      setNoteError('驳回申诉时必须填写审理说明（1–255 字符）');
      return;
    }
    if (trimmed.length > 255) {
      setNoteError('审理说明最多 255 字符');
      return;
    }
    setNoteError('');
    resolveMutation.mutate(activeDetail.id);
  };

  return (
    <div className="space-y-5">
      <div>
        <h1 className="text-xl font-semibold text-slate-900 dark:text-slate-100">
          申诉审理中心
        </h1>
        <p className="mt-1 text-xs text-slate-500 dark:text-slate-400">
          对照原治理记录与用户举证材料审理申诉；账号封禁申诉（USER_BAN）仅管理员可裁决，通过后系统自动联动恢复。
        </p>
      </div>

      {/* 5 类待审角标快筛胶囊 */}
      <div className="flex flex-wrap items-center gap-2">
        <button
          type="button"
          onClick={() => {
            setAppealType('');
            setPage(1);
          }}
          className={cn(
            'inline-flex items-center gap-1.5 rounded-full px-3 py-1.5 text-xs font-medium transition',
            appealType === ''
              ? 'bg-brand-600 text-white'
              : 'bg-white text-slate-700 ring-1 ring-slate-200 hover:bg-slate-50 dark:bg-slate-900 dark:text-slate-300 dark:ring-slate-700',
          )}
        >
          全部类型
          <span className="rounded-full bg-black/10 px-1.5 py-0.5 text-[11px] dark:bg-white/10">
            {counts.data?.total ?? 0}
          </span>
        </button>

        {APPEAL_TYPES.map((type) => {
          const active = appealType === type;
          const cnt = counts.data?.byType?.[type] ?? 0;
          return (
            <button
              key={type}
              type="button"
              onClick={() => {
                setAppealType(type);
                setPage(1);
              }}
              className={cn(
                'inline-flex items-center gap-1.5 rounded-full px-3 py-1.5 text-xs font-medium transition',
                active
                  ? 'bg-brand-600 text-white'
                  : 'bg-white text-slate-700 ring-1 ring-slate-200 hover:bg-slate-50 dark:bg-slate-900 dark:text-slate-300 dark:ring-slate-700',
              )}
            >
              {APPEAL_TYPE_LABELS[type] ?? type}
              <span className="rounded-full bg-black/10 px-1.5 py-0.5 text-[11px] dark:bg-white/10">
                {cnt}
              </span>
            </button>
          );
        })}
      </div>

      {/* 状态 + 申诉人筛选 */}
      <div className="flex flex-wrap items-center justify-between gap-3">
        <select
          aria-label="申诉状态筛选"
          value={status}
          onChange={(e) => {
            setStatus(e.target.value as AppealStatusQuery);
            setPage(1);
          }}
          className="rounded-lg border border-slate-300 bg-white px-3 py-1.5 text-sm outline-none focus:border-brand-500 dark:border-slate-700 dark:bg-slate-900 dark:text-slate-200"
        >
          {STATUS_OPTIONS.map((opt) => (
            <option key={opt.value} value={opt.value}>
              {opt.label}
            </option>
          ))}
        </select>

        <form
          onSubmit={(e) => {
            e.preventDefault();
            setApplicantId(applicantIdInput.trim());
            setPage(1);
          }}
          className="flex items-center gap-2"
        >
          <input
            type="text"
            value={applicantIdInput}
            onChange={(e) => setApplicantIdInput(e.target.value)}
            placeholder="按申诉人 ID 精确筛选"
            className="w-48 rounded-lg border border-slate-300 bg-white px-3 py-1.5 text-sm outline-none focus:border-brand-500 dark:border-slate-700 dark:bg-slate-900"
          />
          <button
            type="submit"
            className="rounded-lg bg-brand-600 px-3 py-1.5 text-sm font-medium text-white hover:bg-brand-700"
          >
            筛选
          </button>
        </form>
      </div>

      {/* 列表 */}
      {appeals.isLoading ? (
        <ListSkeleton rows={5} />
      ) : appeals.isError ? (
        <ErrorState
          message={
            appeals.error instanceof Error
              ? appeals.error.message
              : '申诉列表加载失败'
          }
          onRetry={() => void appeals.refetch()}
        />
      ) : (appeals.data?.list ?? []).length === 0 ? (
        <EmptyState
          title="暂无申诉工单"
          description="当前筛选条件下没有待审或历史申诉。"
        />
      ) : (
        <div className="overflow-hidden rounded-xl border border-slate-200 bg-white dark:border-slate-800 dark:bg-slate-900">
          <ul className="divide-y divide-slate-100 dark:divide-slate-800">
            {(appeals.data?.list ?? []).map((item) => {
              const stMeta =
                APPEAL_STATUS_META[item.status] ?? APPEAL_STATUS_META.PENDING;
              return (
                <li
                  key={item.id}
                  className="flex flex-col gap-3 p-4 sm:flex-row sm:items-center sm:justify-between"
                >
                  <div className="min-w-0 flex-1 space-y-1.5">
                    <div className="flex flex-wrap items-center gap-2">
                      <span
                        className={cn(
                          'rounded-full px-2 py-0.5 text-[11px] font-medium',
                          stMeta.badgeClass,
                        )}
                      >
                        {stMeta.label}
                      </span>
                      <span className="rounded bg-slate-100 px-2 py-0.5 text-[11px] font-medium text-slate-700 dark:bg-slate-800 dark:text-slate-300">
                        {APPEAL_TYPE_LABELS[item.appealType] ?? item.appealType}
                      </span>
                      <span className="font-mono text-xs text-slate-400">
                        {REPORT_TARGET_LABELS[item.targetType] ??
                          item.targetType}{' '}
                        #{item.targetId}
                      </span>
                    </div>

                    <p className="truncate text-sm font-medium text-slate-900 dark:text-slate-100">
                      {item.targetTitle ?? '（暂无目标标题快照）'}
                    </p>

                    <div className="flex flex-wrap items-center gap-x-3 gap-y-1 text-xs text-slate-500 dark:text-slate-400">
                      <span>工单 #{item.id}</span>
                      <span>
                        申诉人：{item.applicant?.nickname ?? '未知'}（#
                        {item.applicant?.id ?? '--'}）
                      </span>
                      <span>提交于 {formatDateTime(item.createdAt)}</span>
                      {item.restorationStatus && (
                        <span className="text-emerald-600 dark:text-emerald-400">
                          {RESTORATION_STATUS_LABELS[item.restorationStatus] ??
                            item.restorationStatus}
                        </span>
                      )}
                    </div>
                  </div>

                  <button
                    type="button"
                    onClick={() => setActiveAppealId(item.id)}
                    className="shrink-0 rounded-lg border border-slate-300 px-3 py-1.5 text-xs font-medium text-slate-700 hover:bg-slate-50 dark:border-slate-700 dark:text-slate-200 dark:hover:bg-slate-800"
                  >
                    {item.status === 'PENDING' ? '审理详情' : '查看详情'}
                  </button>
                </li>
              );
            })}
          </ul>
        </div>
      )}

      {appeals.data && (
        <Pagination
          page={appeals.data.page}
          pageSize={appeals.data.pageSize}
          total={appeals.data.total}
          onChange={setPage}
        />
      )}

      {/* 申诉审理抽屉 */}
      {activeAppealId &&
        createPortal(
          <div
            className="fixed inset-0 z-50 flex justify-end bg-slate-900/40 backdrop-blur-xs"
            role="dialog"
            aria-modal="true"
            aria-label="申诉审理详情"
            onClick={() => setActiveAppealId(null)}
          >
            <div
              className="flex h-full w-full max-w-xl flex-col bg-white shadow-2xl dark:bg-slate-900"
              onClick={(e) => e.stopPropagation()}
            >
              <div className="flex items-center justify-between border-b border-slate-200 px-5 py-4 dark:border-slate-800">
                <h2 className="text-base font-semibold text-slate-900 dark:text-slate-100">
                  申诉详情与审理 #{activeAppealId}
                </h2>
                <button
                  type="button"
                  onClick={() => setActiveAppealId(null)}
                  aria-label="关闭详情"
                  className="rounded-lg p-1 text-slate-400 hover:bg-slate-100 dark:hover:bg-slate-800"
                >
                  <X className="h-4 w-4" />
                </button>
              </div>

              <div className="min-h-0 flex-1 space-y-4 overflow-y-auto p-5 text-sm">
                {detail.isLoading ? (
                  <ListSkeleton rows={4} />
                ) : !activeDetail ? (
                  <p className="text-slate-400">申诉详情不存在</p>
                ) : (
                  <>
                    {/* 风险警告条 */}
                    {!activeDetail.ownershipVerified && (
                      <div className="flex items-start gap-2 rounded-lg border border-amber-200 bg-amber-50 p-3 text-xs text-amber-800 dark:border-amber-900/60 dark:bg-amber-950/40 dark:text-amber-300">
                        <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0" />
                        目标已删除无法自动强校验归属，请人工核对申诉人与举证材料。
                      </div>
                    )}
                    {activeDetail.targetGone && (
                      <div className="flex items-start gap-2 rounded-lg border border-rose-200 bg-rose-50 p-3 text-xs text-rose-800 dark:border-rose-900/60 dark:bg-rose-950/40 dark:text-rose-300">
                        <ShieldAlert className="mt-0.5 h-4 w-4 shrink-0" />
                        目标已不存在或不可恢复，即使通过也无法自动恢复原文。
                      </div>
                    )}

                    {/* 原治理记录对照 */}
                    <section className="rounded-xl border border-slate-200 p-4 dark:border-slate-800">
                      <div className="mb-2 flex items-center justify-between">
                        <h3 className="text-xs font-semibold text-slate-500">
                          原治理动作依据
                        </h3>
                        {(() => {
                          if (activeDetail.targetGone) return null;
                          const link = resolveGovernanceTargetLink(
                            activeDetail.targetType,
                            activeDetail.targetId,
                            activeDetail.contextId,
                          );
                          return link ? (
                            <Link
                              to={link}
                              target="_blank"
                              rel="noreferrer"
                              className="inline-flex items-center gap-1 text-xs font-medium text-brand-600 hover:underline dark:text-brand-400"
                            >
                              查看目标
                              <ExternalLink className="h-3 w-3" />
                            </Link>
                          ) : null;
                        })()}
                      </div>
                      {activeDetail.originLog ? (
                        <div className="space-y-1 text-xs text-slate-700 dark:text-slate-300">
                          <p>
                            原日志 ID：#{activeDetail.originLog.logId ?? '--'} ·
                            原处置人 ID：#
                            {activeDetail.originLog.operatorId ?? '--'}
                          </p>
                          <p className="rounded-lg bg-slate-50 p-2.5 dark:bg-slate-800/70">
                            原处罚/驳回原因：
                            {activeDetail.originLog.reason || '未记录'}
                          </p>
                        </div>
                      ) : (
                        <p className="text-xs text-slate-400">
                          暂无对应历史治理日志快照
                        </p>
                      )}
                    </section>

                    {/* 申诉理由与举证图 */}
                    <section className="rounded-xl border border-slate-200 p-4 dark:border-slate-800">
                      <h3 className="mb-2 text-xs font-semibold text-slate-500">
                        用户申诉理由与举证
                      </h3>
                      <p className="whitespace-pre-wrap text-xs leading-relaxed text-slate-800 dark:text-slate-200">
                        {activeDetail.reason}
                      </p>

                      {activeDetail.evidenceUrls &&
                        activeDetail.evidenceUrls.length > 0 && (
                          <div className="mt-3">
                            <p className="mb-1.5 flex items-center gap-1 text-xs text-slate-500">
                              <ImageIcon className="h-3.5 w-3.5" />
                              举证图片（点击放大预览）
                            </p>
                            <div className="grid grid-cols-3 gap-2">
                              {activeDetail.evidenceUrls.map((url) => {
                                const resolved = resolveAssetUrl(url) ?? url;
                                return (
                                  <button
                                    key={url}
                                    type="button"
                                    onClick={() => setLightboxUrl(resolved)}
                                    className="overflow-hidden rounded-lg border border-slate-200 bg-slate-50 transition hover:opacity-90 dark:border-slate-700 dark:bg-slate-800"
                                  >
                                    <img
                                      src={resolved}
                                      alt="申诉举证图"
                                      className="h-20 w-full object-cover"
                                    />
                                  </button>
                                );
                              })}
                            </div>
                          </div>
                        )}
                    </section>

                    {/* 审理表单 / 已审结果 */}
                    {canResolveStatus ? (
                      <form
                        onSubmit={handleSubmitResolve}
                        className="space-y-4 border-t border-slate-200 pt-4 dark:border-slate-800"
                      >
                        <h3 className="text-sm font-semibold text-slate-900 dark:text-slate-100">
                          审理裁决
                        </h3>

                        {banRestricted && (
                          <div className="rounded-lg border border-rose-200 bg-rose-50 p-3 text-xs font-medium text-rose-700 dark:border-rose-900/60 dark:bg-rose-950/40 dark:text-rose-300">
                            账号封禁申诉仅限管理员（ADMIN）审理
                          </div>
                        )}
                        {selfAppealRestricted && (
                          <div className="rounded-lg border border-rose-200 bg-rose-50 p-3 text-xs font-medium text-rose-700 dark:border-rose-900/60 dark:bg-rose-950/40 dark:text-rose-300">
                            不能审理本人提交的申诉
                          </div>
                        )}
                        {sameOperatorRestricted && (
                          <div className="rounded-lg border border-amber-200 bg-amber-50 p-3 text-xs font-medium text-amber-800 dark:border-amber-900/60 dark:bg-amber-950/40 dark:text-amber-300">
                            原处罚/驳回为你本人处置，按回避规则仅限其他版主或管理员审理
                          </div>
                        )}

                        <div className="flex gap-2">
                          <button
                            type="button"
                            disabled={resolveBlocked}
                            onClick={() => setDecision('APPROVE')}
                            className={cn(
                              'flex-1 rounded-lg border px-3 py-2 text-xs font-medium transition disabled:cursor-not-allowed disabled:opacity-50',
                              decision === 'APPROVE'
                                ? 'border-emerald-500 bg-emerald-50 text-emerald-700 dark:bg-emerald-950/50 dark:text-emerald-300'
                                : 'border-slate-200 text-slate-600 dark:border-slate-700 dark:text-slate-300',
                            )}
                          >
                            通过并联动恢复
                          </button>
                          <button
                            type="button"
                            disabled={resolveBlocked}
                            onClick={() => setDecision('REJECT')}
                            className={cn(
                              'flex-1 rounded-lg border px-3 py-2 text-xs font-medium transition disabled:cursor-not-allowed disabled:opacity-50',
                              decision === 'REJECT'
                                ? 'border-rose-500 bg-rose-50 text-rose-700 dark:bg-rose-950/50 dark:text-rose-300'
                                : 'border-slate-200 text-slate-600 dark:border-slate-700 dark:text-slate-300',
                            )}
                          >
                            驳回申诉
                          </button>
                        </div>

                        <div>
                          <label className="mb-1.5 block text-xs font-medium text-slate-600 dark:text-slate-300">
                            {decision === 'REJECT'
                              ? '驳回说明（必填 1–255 字符）'
                              : '审理说明（可选，≤ 255 字符）'}
                          </label>
                          <textarea
                            rows={3}
                            disabled={resolveBlocked}
                            value={handleNote}
                            onChange={(e) => setHandleNote(e.target.value)}
                            maxLength={255}
                            placeholder={
                              decision === 'REJECT'
                                ? '请填写驳回该申诉的依据…'
                                : '可选说明…'
                            }
                            className="w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-xs outline-none focus:border-brand-500 disabled:opacity-50 dark:border-slate-700 dark:bg-slate-800"
                          />
                          {noteError && (
                            <p className="mt-1 text-xs text-rose-600 dark:text-rose-400">
                              {noteError}
                            </p>
                          )}
                        </div>

                        <button
                          type="submit"
                          disabled={resolveBlocked || resolveMutation.isPending}
                          className="w-full rounded-lg bg-brand-600 py-2 text-sm font-medium text-white hover:bg-brand-700 disabled:cursor-not-allowed disabled:opacity-50"
                        >
                          {resolveMutation.isPending ? '提交中…' : '提交审理结论'}
                        </button>
                      </form>
                    ) : (
                      <section className="space-y-1.5 border-t border-slate-200 pt-4 text-xs dark:border-slate-800">
                        <p className="font-semibold text-slate-900 dark:text-slate-100">
                          审理结果与恢复状态
                        </p>
                        <p>
                          工单状态：
                          {(
                            APPEAL_STATUS_META[activeDetail.status] ??
                            APPEAL_STATUS_META.PENDING
                          ).label}
                        </p>
                        {activeDetail.restorationStatus && (
                          <p className="font-medium text-emerald-700 dark:text-emerald-400">
                            联动恢复：
                            {RESTORATION_STATUS_LABELS[
                              activeDetail.restorationStatus
                            ] ?? activeDetail.restorationStatus}
                          </p>
                        )}
                        <p>
                          审理人：
                          {activeDetail.handledBy?.nickname ?? '系统/无'}
                        </p>
                        <p>
                          审理时间：{formatDateTime(activeDetail.handledAt)}
                        </p>
                        <p>审理说明：{activeDetail.handleNote || '无'}</p>
                      </section>
                    )}
                  </>
                )}
              </div>
            </div>
          </div>,
          document.body,
        )}

      {/* 举证大图预览 Lightbox */}
      {lightboxUrl &&
        createPortal(
          <div
            className="fixed inset-0 z-[60] flex items-center justify-center bg-black/80 p-4"
            onClick={() => setLightboxUrl(null)}
          >
            <button
              type="button"
              onClick={() => setLightboxUrl(null)}
              aria-label="关闭大图预览"
              className="absolute top-4 right-4 rounded-full bg-white/10 p-2 text-white hover:bg-white/20"
            >
              <X className="h-5 w-5" />
            </button>
            <img
              src={lightboxUrl}
              alt="举证预览"
              className="max-h-[90vh] max-w-[90vw] rounded-lg object-contain"
              onClick={(e) => e.stopPropagation()}
            />
          </div>,
          document.body,
        )}
    </div>
  );
}
