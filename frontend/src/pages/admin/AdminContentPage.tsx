import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  ExternalLink,
  Eye,
  EyeOff,
  Lock,
  Pin,
  Search,
  Star,
  Trash2,
  Unlock,
} from 'lucide-react';
import {
  batchModerateContent,
  deleteAdminPost,
  deleteAdminQuestion,
  listAdminPosts,
  listAdminQuestions,
  setAdminPostFeatured,
  setAdminPostHidden,
  setAdminPostLocked,
  setAdminPostPinned,
  setAdminQuestionFeatured,
  setAdminQuestionHidden,
  setAdminQuestionLocked,
  setAdminQuestionPinned,
} from '@/api/adminContent';
import { BatchResultModal } from '@/components/admin/BatchResultModal';
import { ContentModerationModal } from '@/components/admin/ContentModerationModal';
import { EmptyState } from '@/components/common/EmptyState';
import { ErrorState, ListSkeleton } from '@/components/common/LoadingSkeleton';
import { Pagination } from '@/components/content/Pagination';
import { StatusBadge } from '@/components/content/StatusBadge';
import { useAuthStore } from '@/stores/authStore';
import type {
  AdminPostStatusQuery,
  AdminQuestionStatusQuery,
  BatchOperationResponse,
  ModerationActionType,
} from '@/types/admin';
import type { PostListItem, QuestionListItem } from '@/types/content';
import { MODERATION_ACTION_LABELS } from '@/utils/adminLabels';
import { formatDateTime } from '@/utils/format';
import { cn } from '@/utils/cn';
import { toast } from 'sonner';

type ContentTab = 'POST' | 'QUESTION';

const POST_STATUS_OPTIONS: { value: AdminPostStatusQuery; label: string }[] = [
  { value: 'ALL', label: '全部状态' },
  { value: 'PUBLISHED', label: '已发布' },
  { value: 'PENDING', label: '待审核' },
  { value: 'REJECTED', label: '已驳回' },
  { value: 'HIDDEN', label: '已隐藏' },
  { value: 'DRAFT', label: '草稿' },
];

const QUESTION_STATUS_OPTIONS: {
  value: AdminQuestionStatusQuery;
  label: string;
}[] = [
  { value: 'ALL', label: '全部状态' },
  { value: 'PUBLISHED', label: '已发布' },
  { value: 'PENDING', label: '待审核' },
  { value: 'REJECTED', label: '已驳回' },
  { value: 'HIDDEN', label: '已隐藏' },
];

const BATCH_ACTIONS: ModerationActionType[] = [
  'HIDE',
  'UNHIDE',
  'LOCK',
  'UNLOCK',
  'PIN',
  'UNPIN',
  'FEATURE',
  'UNFEATURE',
  'DELETE',
];

interface SingleModModalState {
  targetType: ContentTab;
  id: string;
  title: string;
  action: ModerationActionType;
}

/** 后台内容管理与单条/批量处置：/admin/content（MODERATOR + ADMIN）。 */
export function AdminContentPage() {
  const queryClient = useQueryClient();
  const currentUser = useAuthStore((state) => state.user);
  const [tab, setTab] = useState<ContentTab>('POST');
  const [status, setStatus] = useState<AdminPostStatusQuery>('ALL');
  const [keywordInput, setKeywordInput] = useState('');
  const [keyword, setKeyword] = useState('');
  const [page, setPage] = useState(1);
  const [selectedIds, setSelectedIds] = useState<string[]>([]);

  const [batchAction, setBatchAction] = useState<ModerationActionType>('HIDE');
  const [batchReason, setBatchReason] = useState('');
  const [convergeReports, setConvergeReports] = useState(true);
  const [batchResult, setBatchResult] =
    useState<BatchOperationResponse | null>(null);
  const [singleModal, setSingleModal] = useState<SingleModModalState | null>(
    null,
  );

  // 切换到问题 Tab 时自动收起 DRAFT（后端问题无 DRAFT 状态）
  const handleTabChange = (next: ContentTab) => {
    setTab(next);
    setPage(1);
    setSelectedIds([]);
    if (next === 'QUESTION' && status === 'DRAFT') {
      setStatus('ALL');
    }
  };

  useEffect(() => {
    setSelectedIds([]);
  }, [tab, page, status, keyword]);

  const postsQuery = useQuery({
    queryKey: ['admin-content-posts', status, keyword, page],
    queryFn: () => listAdminPosts({ status, keyword, page, pageSize: 10 }),
    enabled: tab === 'POST',
  });

  const questionsQuery = useQuery({
    queryKey: ['admin-content-questions', status, keyword, page],
    queryFn: () =>
      listAdminQuestions({
        status: status === 'DRAFT' ? 'ALL' : status,
        keyword,
        page,
        pageSize: 10,
      }),
    enabled: tab === 'QUESTION',
  });

  const activeQuery = tab === 'POST' ? postsQuery : questionsQuery;

  const invalidateList = () => {
    void queryClient.invalidateQueries({ queryKey: ['admin-content-posts'] });
    void queryClient.invalidateQueries({
      queryKey: ['admin-content-questions'],
    });
  };

  const singleMutation = useMutation({
    mutationFn: async (vars: {
      targetType: ContentTab;
      id: string;
      action: ModerationActionType;
      reason: string;
    }) => {
      const { targetType, id, action, reason } = vars;
      if (targetType === 'POST') {
        switch (action) {
          case 'PIN':
            return setAdminPostPinned(id, true, reason);
          case 'UNPIN':
            return setAdminPostPinned(id, false, reason);
          case 'FEATURE':
            return setAdminPostFeatured(id, true, reason);
          case 'UNFEATURE':
            return setAdminPostFeatured(id, false, reason);
          case 'HIDE':
            return setAdminPostHidden(id, true, reason);
          case 'UNHIDE':
            return setAdminPostHidden(id, false, reason);
          case 'LOCK':
            return setAdminPostLocked(id, true, reason);
          case 'UNLOCK':
            return setAdminPostLocked(id, false, reason);
          case 'DELETE':
            return deleteAdminPost(id, reason);
        }
      } else {
        switch (action) {
          case 'PIN':
            return setAdminQuestionPinned(id, true, reason);
          case 'UNPIN':
            return setAdminQuestionPinned(id, false, reason);
          case 'FEATURE':
            return setAdminQuestionFeatured(id, true, reason);
          case 'UNFEATURE':
            return setAdminQuestionFeatured(id, false, reason);
          case 'HIDE':
            return setAdminQuestionHidden(id, true, reason);
          case 'UNHIDE':
            return setAdminQuestionHidden(id, false, reason);
          case 'LOCK':
            return setAdminQuestionLocked(id, true, reason);
          case 'UNLOCK':
            return setAdminQuestionLocked(id, false, reason);
          case 'DELETE':
            return deleteAdminQuestion(id, reason);
        }
      }
    },
    onSuccess: (_, vars) => {
      toast.success(`已执行「${MODERATION_ACTION_LABELS[vars.action]}」`);
      setSingleModal(null);
      invalidateList();
    },
    onError: (err: Error) => toast.error(err.message || '内容处置失败'),
  });

  const batchMutation = useMutation({
    mutationFn: batchModerateContent,
    onSuccess: (res) => {
      setSelectedIds([]);
      setBatchReason('');
      setBatchResult(res);
      invalidateList();
    },
    onError: (err: Error) => toast.error(err.message || '批量处置失败'),
  });

  const listItems: (PostListItem | QuestionListItem)[] =
    (tab === 'POST' ? postsQuery.data?.list : questionsQuery.data?.list) ?? [];
  const total =
    (tab === 'POST' ? postsQuery.data?.total : questionsQuery.data?.total) ?? 0;

  const allChecked =
    listItems.length > 0 &&
    listItems.every((item) => selectedIds.includes(item.id));

  const toggleAll = () => {
    if (allChecked) {
      setSelectedIds([]);
      return;
    }
    setSelectedIds(listItems.map((it) => it.id).slice(0, 50));
  };

  const toggleOne = (id: string) => {
    setSelectedIds((prev) => {
      if (prev.includes(id)) return prev.filter((item) => item !== id);
      if (prev.length >= 50) {
        toast.warning('单次批量处置最多 50 项');
        return prev;
      }
      return [...prev, id];
    });
  };

  const handleBatchSubmit = () => {
    if (selectedIds.length === 0) return;
    batchMutation.mutate({
      action: batchAction,
      items: selectedIds.map((targetId) => ({ targetType: tab, targetId })),
      reason: batchReason.trim() || undefined,
      convergePendingReports:
        batchAction === 'HIDE' || batchAction === 'DELETE'
          ? convergeReports
          : undefined,
    });
  };

  const statusOptions =
    tab === 'POST' ? POST_STATUS_OPTIONS : QUESTION_STATUS_OPTIONS;

  return (
    <div className="space-y-5">
      <div>
        <h1 className="text-xl font-semibold text-slate-900 dark:text-slate-100">
          内容管理与处置
        </h1>
        <p className="mt-1 text-xs text-slate-500 dark:text-slate-400">
          管理全站帖子与问题状态；支持置顶、加精、隐藏/恢复显示、锁定与批量处置（最多
          50 项）。
        </p>
      </div>

      {/* Tab + 筛选栏 */}
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex rounded-lg bg-slate-100 p-1 dark:bg-slate-800">
          <button
            type="button"
            onClick={() => handleTabChange('POST')}
            className={cn(
              'rounded-md px-3.5 py-1.5 text-sm font-medium transition',
              tab === 'POST'
                ? 'bg-white text-slate-900 shadow-xs dark:bg-slate-900 dark:text-slate-100'
                : 'text-slate-600 dark:text-slate-300',
            )}
          >
            帖子列表
          </button>
          <button
            type="button"
            onClick={() => handleTabChange('QUESTION')}
            className={cn(
              'rounded-md px-3.5 py-1.5 text-sm font-medium transition',
              tab === 'QUESTION'
                ? 'bg-white text-slate-900 shadow-xs dark:bg-slate-900 dark:text-slate-100'
                : 'text-slate-600 dark:text-slate-300',
            )}
          >
            问题列表
          </button>
        </div>

        <form
          onSubmit={(e) => {
            e.preventDefault();
            setKeyword(keywordInput.trim());
            setPage(1);
          }}
          className="flex flex-wrap items-center gap-2"
        >
          <select
            aria-label="内容状态筛选"
            value={status}
            onChange={(e) => {
              setStatus(e.target.value as AdminPostStatusQuery);
              setPage(1);
            }}
            className="rounded-lg border border-slate-300 bg-white px-3 py-1.5 text-sm text-slate-800 outline-none focus:border-brand-500 dark:border-slate-700 dark:bg-slate-900 dark:text-slate-200"
          >
            {statusOptions.map((opt) => (
              <option key={opt.value} value={opt.value}>
                {opt.label}
              </option>
            ))}
          </select>

          <div className="relative">
            <Search className="pointer-events-none absolute top-1/2 left-2.5 h-4 w-4 -translate-y-1/2 text-slate-400" />
            <input
              type="text"
              value={keywordInput}
              onChange={(e) => setKeywordInput(e.target.value)}
              placeholder="搜索标题或正文关键词…"
              className="w-52 rounded-lg border border-slate-300 bg-white py-1.5 pr-3 pl-8 text-sm outline-none focus:border-brand-500 dark:border-slate-700 dark:bg-slate-900 dark:text-slate-100"
            />
          </div>

          <button
            type="submit"
            className="rounded-lg bg-brand-600 px-3.5 py-1.5 text-sm font-medium text-white hover:bg-brand-700"
          >
            筛选
          </button>
        </form>
      </div>

      {/* 批量工具栏 */}
      {selectedIds.length > 0 && (
        <div className="flex flex-wrap items-center gap-3 rounded-xl border border-brand-200 bg-brand-50 px-4 py-3 dark:border-brand-900/60 dark:bg-brand-950/40">
          <span className="text-sm font-medium text-brand-900 dark:text-brand-200">
            已选 {selectedIds.length} 项
          </span>

          <select
            aria-label="批量处置动作"
            value={batchAction}
            onChange={(e) =>
              setBatchAction(e.target.value as ModerationActionType)
            }
            className="rounded-lg border border-slate-300 bg-white px-2.5 py-1.5 text-xs font-medium dark:border-slate-700 dark:bg-slate-900"
          >
            {BATCH_ACTIONS.map((act) => (
              <option key={act} value={act}>
                {MODERATION_ACTION_LABELS[act]}（{act}）
              </option>
            ))}
          </select>

          <input
            type="text"
            value={batchReason}
            onChange={(e) => setBatchReason(e.target.value)}
            maxLength={500}
            placeholder="可选处置原因（≤500字）"
            className="w-48 rounded-lg border border-slate-300 bg-white px-2.5 py-1.5 text-xs outline-none dark:border-slate-700 dark:bg-slate-900"
          />

          {(batchAction === 'HIDE' || batchAction === 'DELETE') && (
            <label className="inline-flex cursor-pointer items-center gap-1.5 text-xs text-slate-700 dark:text-slate-300">
              <input
                type="checkbox"
                checked={convergeReports}
                onChange={(e) => setConvergeReports(e.target.checked)}
                className="rounded border-slate-300 text-brand-600"
              />
              自动收敛关联待处理举报
            </label>
          )}

          <button
            type="button"
            disabled={batchMutation.isPending}
            onClick={handleBatchSubmit}
            className={cn(
              'ml-auto rounded-lg px-3.5 py-1.5 text-xs font-medium text-white disabled:opacity-50',
              batchAction === 'DELETE'
                ? 'bg-rose-600 hover:bg-rose-700'
                : 'bg-brand-600 hover:bg-brand-700',
            )}
          >
            {batchMutation.isPending ? '执行中…' : '执行批量处置'}
          </button>
        </div>
      )}

      {/* 内容列表 */}
      {activeQuery.isLoading ? (
        <ListSkeleton rows={5} />
      ) : activeQuery.isError ? (
        <ErrorState
          message={
            activeQuery.error instanceof Error
              ? activeQuery.error.message
              : '加载内容失败'
          }
          onRetry={() => void activeQuery.refetch()}
        />
      ) : listItems.length === 0 ? (
        <EmptyState
          title="没有找到匹配内容"
          description="可调整状态筛选或关键词重试。"
        />
      ) : (
        <div className="overflow-hidden rounded-xl border border-slate-200 bg-white dark:border-slate-800 dark:bg-slate-900">
          <div className="flex items-center justify-between border-b border-slate-100 px-4 py-2.5 text-xs text-slate-500 dark:border-slate-800">
            <label className="inline-flex cursor-pointer items-center gap-2">
              <input
                type="checkbox"
                checked={allChecked}
                onChange={toggleAll}
                className="rounded border-slate-300 text-brand-600"
              />
              全选本页
            </label>
            <span>共 {total} 条记录</span>
          </div>

          <ul className="divide-y divide-slate-100 dark:divide-slate-800">
            {listItems.map((item) => {
              const hidden = item.status === 'HIDDEN';
              const targetHref =
                tab === 'POST' ? `/posts/${item.id}` : `/questions/${item.id}`;
              const modRestricted =
                currentUser?.role === 'MODERATOR' &&
                item.author.role !== 'USER';

              return (
                <li
                  key={item.id}
                  className="flex flex-col gap-3 p-4 lg:flex-row lg:items-center lg:justify-between"
                >
                  <div className="flex min-w-0 flex-1 gap-3">
                    <input
                      type="checkbox"
                      checked={selectedIds.includes(item.id)}
                      onChange={() => toggleOne(item.id)}
                      aria-label={`选择内容 ${item.id}`}
                      className="mt-1 rounded border-slate-300 text-brand-600"
                    />
                    <div className="min-w-0 flex-1 space-y-1.5">
                      <div className="flex flex-wrap items-center gap-2">
                        <StatusBadge status={item.status} />
                        {item.isPinned && (
                          <span className="inline-flex items-center gap-0.5 rounded-full bg-brand-50 px-2 py-0.5 text-[11px] font-medium text-brand-700 dark:bg-brand-950/60 dark:text-brand-300">
                            <Pin className="h-3 w-3" />
                            置顶
                          </span>
                        )}
                        {item.isFeatured && (
                          <span className="inline-flex items-center gap-0.5 rounded-full bg-amber-50 px-2 py-0.5 text-[11px] font-medium text-amber-700 dark:bg-amber-950/60 dark:text-amber-300">
                            <Star className="h-3 w-3" />
                            加精
                          </span>
                        )}
                        {item.isLocked && (
                          <span className="inline-flex items-center gap-0.5 rounded-full bg-slate-100 px-2 py-0.5 text-[11px] font-medium text-slate-600 dark:bg-slate-800 dark:text-slate-300">
                            <Lock className="h-3 w-3" />
                            已锁定
                          </span>
                        )}
                        <h3 className="truncate text-sm font-semibold text-slate-900 dark:text-slate-100">
                          {item.title}
                        </h3>
                        {!hidden && (
                          <Link
                            to={targetHref}
                            target="_blank"
                            rel="noreferrer"
                            className="inline-flex items-center gap-0.5 text-xs text-brand-600 hover:underline dark:text-brand-400"
                          >
                            详情
                            <ExternalLink className="h-3 w-3" />
                          </Link>
                        )}
                      </div>

                      <div className="flex flex-wrap items-center gap-x-3 gap-y-1 text-xs text-slate-500 dark:text-slate-400">
                        <span className="font-mono">#{item.id}</span>
                        <span>作者：{item.author.nickname}</span>
                        <span>板块：{item.board.name}</span>
                        <span>创建于 {formatDateTime(item.createdAt)}</span>
                      </div>
                    </div>
                  </div>

                  {/* 单条快捷动作 */}
                  <div className="flex flex-wrap items-center gap-1.5 pl-7 lg:pl-0">
                    <ActionChip
                      disabled={modRestricted}
                      active={item.isPinned}
                      label={item.isPinned ? '取消置顶' : '置顶'}
                      icon={<Pin className="h-3 w-3" />}
                      onClick={() =>
                        setSingleModal({
                          targetType: tab,
                          id: item.id,
                          title: item.title,
                          action: item.isPinned ? 'UNPIN' : 'PIN',
                        })
                      }
                    />
                    <ActionChip
                      disabled={modRestricted}
                      active={item.isFeatured}
                      label={item.isFeatured ? '取消加精' : '加精'}
                      icon={<Star className="h-3 w-3" />}
                      onClick={() =>
                        setSingleModal({
                          targetType: tab,
                          id: item.id,
                          title: item.title,
                          action: item.isFeatured ? 'UNFEATURE' : 'FEATURE',
                        })
                      }
                    />
                    <ActionChip
                      disabled={modRestricted}
                      active={item.isLocked}
                      label={item.isLocked ? '解锁' : '锁定'}
                      icon={
                        item.isLocked ? (
                          <Unlock className="h-3 w-3" />
                        ) : (
                          <Lock className="h-3 w-3" />
                        )
                      }
                      onClick={() =>
                        setSingleModal({
                          targetType: tab,
                          id: item.id,
                          title: item.title,
                          action: item.isLocked ? 'UNLOCK' : 'LOCK',
                        })
                      }
                    />
                    <ActionChip
                      disabled={modRestricted}
                      active={hidden}
                      label={hidden ? '恢复显示' : '隐藏'}
                      icon={
                        hidden ? (
                          <Eye className="h-3 w-3" />
                        ) : (
                          <EyeOff className="h-3 w-3" />
                        )
                      }
                      onClick={() =>
                        setSingleModal({
                          targetType: tab,
                          id: item.id,
                          title: item.title,
                          action: hidden ? 'UNHIDE' : 'HIDE',
                        })
                      }
                    />
                    <button
                      type="button"
                      disabled={modRestricted}
                      onClick={() =>
                        setSingleModal({
                          targetType: tab,
                          id: item.id,
                          title: item.title,
                          action: 'DELETE',
                        })
                      }
                      className="inline-flex items-center gap-1 rounded-lg border border-rose-200 px-2.5 py-1 text-xs font-medium text-rose-600 hover:bg-rose-50 disabled:cursor-not-allowed disabled:opacity-40 dark:border-rose-900/50 dark:text-rose-400 dark:hover:bg-rose-950/40"
                    >
                      <Trash2 className="h-3 w-3" />
                      删除
                    </button>
                  </div>
                </li>
              );
            })}
          </ul>
        </div>
      )}

      {activeQuery.data && (
        <Pagination
          page={activeQuery.data.page}
          pageSize={activeQuery.data.pageSize}
          total={activeQuery.data.total}
          onChange={setPage}
        />
      )}

      <ContentModerationModal
        open={Boolean(singleModal)}
        title={
          singleModal
            ? `${MODERATION_ACTION_LABELS[singleModal.action]}：${singleModal.title}`
            : ''
        }
        description={
          singleModal?.action === 'DELETE'
            ? '删除后内容不可访问，并将同步扣减计数与记录治理审计。'
            : undefined
        }
        danger={singleModal?.action === 'DELETE'}
        confirmText={
          singleModal
            ? `确认${MODERATION_ACTION_LABELS[singleModal.action]}`
            : '确认'
        }
        loading={singleMutation.isPending}
        onConfirm={(reason) => {
          if (!singleModal) return;
          singleMutation.mutate({
            targetType: singleModal.targetType,
            id: singleModal.id,
            action: singleModal.action,
            reason,
          });
        }}
        onCancel={() => setSingleModal(null)}
      />

      <BatchResultModal
        open={Boolean(batchResult)}
        title="批量内容处置结果"
        result={batchResult}
        onClose={() => setBatchResult(null)}
      />
    </div>
  );
}

function ActionChip({
  label,
  icon,
  active,
  disabled,
  onClick,
}: {
  label: string;
  icon: React.ReactNode;
  active?: boolean;
  disabled?: boolean;
  onClick: () => void;
}) {
  return (
    <button
      type="button"
      disabled={disabled}
      onClick={onClick}
      className={cn(
        'inline-flex items-center gap-1 rounded-lg border px-2.5 py-1 text-xs font-medium transition disabled:cursor-not-allowed disabled:opacity-40',
        active
          ? 'border-brand-300 bg-brand-50 text-brand-700 dark:border-brand-800 dark:bg-brand-950/60 dark:text-brand-300'
          : 'border-slate-200 text-slate-600 hover:bg-slate-50 dark:border-slate-700 dark:text-slate-300 dark:hover:bg-slate-800',
      )}
    >
      {icon}
      {label}
    </button>
  );
}
