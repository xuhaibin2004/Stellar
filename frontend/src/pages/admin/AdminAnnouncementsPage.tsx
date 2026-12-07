import { useEffect, useState } from 'react';
import { createPortal } from 'react-dom';
import { Link } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Archive,
  BarChart2,
  BellRing,
  CalendarClock,
  CalendarX2,
  Edit3,
  ExternalLink,
  Megaphone,
  Pin,
  Plus,
  Send,
  Trash2,
  X,
} from 'lucide-react';
import {
  archiveAdminAnnouncement,
  cancelScheduleAdminAnnouncement,
  createAdminAnnouncement,
  deleteAdminAnnouncement,
  getAdminAnnouncementStats,
  listAdminAnnouncements,
  publishAdminAnnouncement,
  scheduleAdminAnnouncement,
  updateAdminAnnouncement,
} from '@/api/adminOps';
import { ConfirmDialog } from '@/components/common/ConfirmDialog';
import { EmptyState } from '@/components/common/EmptyState';
import { ErrorState, ListSkeleton } from '@/components/common/LoadingSkeleton';
import { Pagination } from '@/components/content/Pagination';
import { MarkdownEditor } from '@/components/markdown/MarkdownEditor';
import type {
  AdminAnnouncementItem,
  AdminAnnouncementStatusQuery,
  AnnouncementSaveRequest,
} from '@/types/adminOps';
import type { AnnouncementLevel } from '@/types/announcement';
import {
  ANNOUNCEMENT_LEVEL_META,
  ANNOUNCEMENT_STATUS_META,
} from '@/utils/adminLabels';
import {
  formatDateTime,
  toIsoSecondPrecision,
  toLocalDateTimeInput,
} from '@/utils/format';
import { cn } from '@/utils/cn';
import { toast } from 'sonner';

const STATUS_TABS: { value: AdminAnnouncementStatusQuery; label: string }[] = [
  { value: 'ALL', label: '全部状态' },
  { value: 'DRAFT', label: '草稿' },
  { value: 'SCHEDULED', label: '待定时发布' },
  { value: 'PUBLISHED', label: '已发布' },
  { value: 'ARCHIVED', label: '已归档' },
];

type FormModalState =
  | { kind: 'create' }
  | { kind: 'edit'; item: AdminAnnouncementItem }
  | null;

type ConfirmActionState =
  | {
      kind: 'publish' | 'cancel-schedule' | 'archive' | 'delete';
      item: AdminAnnouncementItem;
    }
  | null;

/** 公告全生命周期、排期与已读统计管理页：/admin/announcements（仅 ADMIN）。 */
export function AdminAnnouncementsPage() {
  const queryClient = useQueryClient();

  const [statusFilter, setStatusFilter] =
    useState<AdminAnnouncementStatusQuery>('ALL');
  const [page, setPage] = useState(1);

  const [formModal, setFormModal] = useState<FormModalState>(null);
  const [scheduleTarget, setScheduleTarget] =
    useState<AdminAnnouncementItem | null>(null);
  const [statsTarget, setStatsTarget] = useState<AdminAnnouncementItem | null>(
    null,
  );
  const [confirmAction, setConfirmAction] = useState<ConfirmActionState>(null);

  // 编辑 / 新建表单状态
  const [titleInput, setTitleInput] = useState('');
  const [contentInput, setContentInput] = useState('');
  const [levelInput, setLevelInput] = useState<AnnouncementLevel>('NORMAL');
  const [pinnedInput, setPinnedInput] = useState(false);
  const [forcePopupInput, setForcePopupInput] = useState(false);
  const [popupExpiresInput, setPopupExpiresInput] = useState('');
  const [formError, setFormError] = useState('');

  // 排期弹窗状态
  const [scheduleAtInput, setScheduleAtInput] = useState('');
  const [scheduleError, setScheduleError] = useState('');

  useEffect(() => {
    if (!formModal) return;
    if (formModal.kind === 'create') {
      setTitleInput('');
      setContentInput('');
      setLevelInput('NORMAL');
      setPinnedInput(false);
      setForcePopupInput(false);
      setPopupExpiresInput('');
    } else {
      const { item } = formModal;
      setTitleInput(item.title);
      setContentInput(item.contentMarkdown);
      setLevelInput(item.level);
      setPinnedInput(Boolean(item.isPinned));
      setForcePopupInput(
        item.level === 'IMPORTANT' && item.forcePopup === 1,
      );
      setPopupExpiresInput(toLocalDateTimeInput(item.popupExpiresAt));
    }
    setFormError('');
  }, [formModal]);

  useEffect(() => {
    if (!scheduleTarget) return;
    const defaultDt =
      toLocalDateTimeInput(scheduleTarget.scheduledPublishAt) ||
      toLocalDateTimeInput(new Date(Date.now() + 3600_000).toISOString());
    setScheduleAtInput(defaultDt);
    setScheduleError('');
  }, [scheduleTarget]);

  const listQuery = useQuery({
    queryKey: ['admin-announcements', statusFilter, page],
    queryFn: () =>
      listAdminAnnouncements({ status: statusFilter, page, pageSize: 10 }),
  });

  const statsQuery = useQuery({
    queryKey: ['admin-announcement-stats', statsTarget?.id],
    queryFn: () => getAdminAnnouncementStats(statsTarget!.id),
    enabled: Boolean(statsTarget),
  });

  const invalidate = () => {
    void queryClient.invalidateQueries({ queryKey: ['admin-announcements'] });
    void queryClient.invalidateQueries({ queryKey: ['announcements-latest'] });
    void queryClient.invalidateQueries({ queryKey: ['announcements'] });
  };

  const createMutation = useMutation({
    mutationFn: createAdminAnnouncement,
    onSuccess: () => {
      toast.success('公告草稿已创建');
      setFormModal(null);
      invalidate();
    },
    onError: (err: Error) => setFormError(err.message || '创建公告失败'),
  });

  const updateMutation = useMutation({
    mutationFn: ({
      id,
      payload,
    }: {
      id: string;
      payload: AnnouncementSaveRequest;
    }) => updateAdminAnnouncement(id, payload),
    onSuccess: () => {
      toast.success('公告内容已保存');
      setFormModal(null);
      invalidate();
    },
    onError: (err: Error) => setFormError(err.message || '更新公告失败'),
  });

  const scheduleMutation = useMutation({
    mutationFn: ({
      id,
      scheduledPublishAt,
    }: {
      id: string;
      scheduledPublishAt: string;
    }) => scheduleAdminAnnouncement(id, { scheduledPublishAt }),
    onSuccess: () => {
      toast.success('定时发布排期已设置');
      setScheduleTarget(null);
      invalidate();
    },
    onError: (err: Error) => setScheduleError(err.message || '设置排期失败'),
  });

  const lifecycleMutation = useMutation({
    mutationFn: async (state: NonNullable<ConfirmActionState>) => {
      if (state.kind === 'publish') {
        return publishAdminAnnouncement(state.item.id);
      }
      if (state.kind === 'cancel-schedule') {
        return cancelScheduleAdminAnnouncement(state.item.id);
      }
      if (state.kind === 'archive') {
        return archiveAdminAnnouncement(state.item.id);
      }
      return deleteAdminAnnouncement(state.item.id);
    },
    onSuccess: (_, vars) => {
      const msg =
        vars.kind === 'publish'
          ? '公告已发布'
          : vars.kind === 'cancel-schedule'
            ? '已撤销定时发布，公告退回草稿'
            : vars.kind === 'archive'
              ? '公告已归档'
              : '公告已删除';
      toast.success(msg);
      setConfirmAction(null);
      invalidate();
    },
    onError: (err: Error) => {
      setConfirmAction(null);
      toast.error(err.message || '操作失败');
    },
  });

  const handleLevelChange = (nextLevel: AnnouncementLevel) => {
    setLevelInput(nextLevel);
    if (nextLevel !== 'IMPORTANT') {
      setForcePopupInput(false);
      setPopupExpiresInput('');
    }
  };

  const handleFormSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    if (!formModal) return;

    const title = titleInput.trim();
    if (title.length < 2 || title.length > 120) {
      setFormError('公告标题须为 2–120 个字符');
      return;
    }

    if (!contentInput.trim() || contentInput.length > 20000) {
      setFormError('公告正文不能为空且不能超过 20000 个字符');
      return;
    }

    const effectiveForcePopup =
      levelInput === 'IMPORTANT' ? forcePopupInput : false;
    let popupExpiresIso: string | null = null;

    if (effectiveForcePopup && popupExpiresInput) {
      const iso = toIsoSecondPrecision(popupExpiresInput);
      if (!iso || Number.isNaN(new Date(iso).getTime())) {
        setFormError('请输入有效的弹窗截止时间');
        return;
      }
      if (new Date(iso).getTime() <= Date.now()) {
        setFormError('强制弹窗截止时间必须晚于当前时间');
        return;
      }
      if (
        formModal.kind === 'edit' &&
        formModal.item.scheduledPublishAt &&
        new Date(iso).getTime() <
          new Date(formModal.item.scheduledPublishAt).getTime()
      ) {
        setFormError('强制弹窗截止时间不能早于当前设定的定时发布时间');
        return;
      }
      popupExpiresIso = iso;
    }

    const payload: AnnouncementSaveRequest = {
      title,
      contentMarkdown: contentInput,
      level: levelInput,
      pinned: pinnedInput,
      forcePopup: effectiveForcePopup,
      popupExpiresAt: popupExpiresIso,
    };

    setFormError('');
    if (formModal.kind === 'create') {
      createMutation.mutate(payload);
    } else {
      updateMutation.mutate({ id: formModal.item.id, payload });
    }
  };

  const handleScheduleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    if (!scheduleTarget) return;
    const iso = toIsoSecondPrecision(scheduleAtInput);
    if (!iso || Number.isNaN(new Date(iso).getTime())) {
      setScheduleError('请选择有效的定时发布时间');
      return;
    }
    if (new Date(iso).getTime() <= Date.now() + 30_000) {
      setScheduleError('定时发布时间须晚于当前时间 30 秒以上');
      return;
    }
    if (
      scheduleTarget.popupExpiresAt &&
      new Date(scheduleTarget.popupExpiresAt).getTime() < new Date(iso).getTime()
    ) {
      setScheduleError('弹窗截止时间不能早于定时发布时间，请调整排期或先编辑弹窗截止时间');
      return;
    }
    setScheduleError('');
    scheduleMutation.mutate({
      id: scheduleTarget.id,
      scheduledPublishAt: iso,
    });
  };

  const items = listQuery.data?.list ?? [];
  const formSaving = createMutation.isPending || updateMutation.isPending;

  return (
    <div className="space-y-5">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="flex items-center gap-2 text-xl font-semibold text-slate-900 dark:text-slate-100">
            <Megaphone className="h-5 w-5 text-brand-600 dark:text-brand-400" />
            公告与弹窗策略管理
          </h1>
          <p className="mt-1 text-xs text-slate-500 dark:text-slate-400">
            支持草稿编辑、定时发布、全站强制弹窗推送及已读/确认人数实时统计。
          </p>
        </div>

        <button
          type="button"
          onClick={() => setFormModal({ kind: 'create' })}
          className="inline-flex items-center gap-1.5 rounded-lg bg-brand-600 px-3.5 py-2 text-sm font-medium text-white transition hover:bg-brand-700"
        >
          <Plus className="h-4 w-4" />
          新建公告
        </button>
      </div>

      {/* 状态过滤 Tab */}
      <div className="flex flex-wrap gap-2">
        {STATUS_TABS.map((tab) => (
          <button
            key={tab.value}
            type="button"
            onClick={() => {
              setStatusFilter(tab.value);
              setPage(1);
            }}
            className={cn(
              'rounded-lg px-3.5 py-1.5 text-sm font-medium transition',
              statusFilter === tab.value
                ? 'bg-brand-600 text-white'
                : 'border border-slate-200 bg-white text-slate-600 hover:bg-slate-50 dark:border-slate-800 dark:bg-slate-900 dark:text-slate-300 dark:hover:bg-slate-800',
            )}
          >
            {tab.label}
          </button>
        ))}
      </div>

      {listQuery.isLoading ? (
        <ListSkeleton rows={5} />
      ) : listQuery.isError ? (
        <ErrorState
          message="加载公告列表失败"
          onRetry={() => void listQuery.refetch()}
        />
      ) : items.length === 0 ? (
        <EmptyState
          title="暂无公告记录"
          description="点击右上角创建新公告并设置发布策略。"
        />
      ) : (
        <div className="space-y-3">
          {items.map((item) => {
            const levelMeta = ANNOUNCEMENT_LEVEL_META[item.level];
            const statusMeta = ANNOUNCEMENT_STATUS_META[item.status];
            return (
              <div
                key={item.id}
                className="rounded-xl border border-slate-200 bg-white p-4 dark:border-slate-800 dark:bg-slate-900"
              >
                <div className="flex flex-col gap-3 sm:flex-row sm:items-start sm:justify-between">
                  <div className="min-w-0 flex-1 space-y-1.5">
                    <div className="flex flex-wrap items-center gap-2">
                      <span
                        className={cn(
                          'rounded-full px-2 py-0.5 text-[11px] font-medium',
                          statusMeta.badgeClass,
                        )}
                      >
                        {statusMeta.label}
                      </span>
                      <span
                        className={cn(
                          'rounded-full px-2 py-0.5 text-[11px] font-medium',
                          levelMeta.badgeClass,
                        )}
                      >
                        {levelMeta.label}
                      </span>
                      {item.isPinned && (
                        <span className="inline-flex items-center gap-1 rounded-full bg-brand-50 px-2 py-0.5 text-[11px] font-medium text-brand-700 dark:bg-brand-950/60 dark:text-brand-300">
                          <Pin className="h-3 w-3" />
                          置顶横幅
                        </span>
                      )}
                      {item.forcePopup === 1 && (
                        <span className="inline-flex items-center gap-1 rounded-full bg-rose-50 px-2 py-0.5 text-[11px] font-medium text-rose-700 dark:bg-rose-950/60 dark:text-rose-300">
                          <BellRing className="h-3 w-3" />
                          强制弹窗
                        </span>
                      )}
                    </div>

                    <div className="flex items-center gap-2">
                      <h2 className="truncate text-base font-semibold text-slate-900 dark:text-slate-100">
                        {item.title}
                      </h2>
                      {item.status === 'PUBLISHED' && (
                        <Link
                          to={`/announcements/${item.id}`}
                          aria-label={`查看已发布公告 ${item.title}`}
                          className="shrink-0 text-slate-400 hover:text-brand-600 dark:hover:text-brand-400"
                        >
                          <ExternalLink className="h-3.5 w-3.5" />
                        </Link>
                      )}
                    </div>

                    <p className="line-clamp-2 text-xs text-slate-600 dark:text-slate-300">
                      {item.summary}
                    </p>

                    <div className="flex flex-wrap items-center gap-x-4 gap-y-1 text-xs text-slate-400">
                      <span>创建人：{item.createdBy.nickname}</span>
                      <span>创建于 {formatDateTime(item.createdAt)}</span>
                      {item.scheduledPublishAt && (
                        <span className="text-sky-600 dark:text-sky-400">
                          计划发布：{formatDateTime(item.scheduledPublishAt)}
                        </span>
                      )}
                      {item.publishedAt && (
                        <span>发布于 {formatDateTime(item.publishedAt)}</span>
                      )}
                      {item.forcePopup === 1 && (
                        <span>
                          弹窗有效期：
                          {item.popupExpiresAt
                            ? `至 ${formatDateTime(item.popupExpiresAt)}`
                            : '发布期持续生效'}
                        </span>
                      )}
                    </div>
                  </div>

                  {/* 按状态动态渲染动作 */}
                  <div className="flex shrink-0 flex-wrap items-center gap-1.5">
                    {item.status !== 'ARCHIVED' && (
                      <button
                        type="button"
                        onClick={() => setFormModal({ kind: 'edit', item })}
                        className="inline-flex items-center gap-1 rounded-lg border border-slate-200 px-2.5 py-1 text-xs font-medium text-slate-700 hover:bg-slate-50 dark:border-slate-700 dark:text-slate-200 dark:hover:bg-slate-800"
                      >
                        <Edit3 className="h-3 w-3" />
                        编辑
                      </button>
                    )}

                    {(item.status === 'DRAFT' ||
                      item.status === 'SCHEDULED' ||
                      item.status === 'ARCHIVED') && (
                      <>
                        <button
                          type="button"
                          onClick={() =>
                            setConfirmAction({ kind: 'publish', item })
                          }
                          className="inline-flex items-center gap-1 rounded-lg border border-emerald-200 px-2.5 py-1 text-xs font-medium text-emerald-700 hover:bg-emerald-50 dark:border-emerald-900/50 dark:text-emerald-300"
                        >
                          <Send className="h-3 w-3" />
                          {item.status === 'ARCHIVED' ? '重新发布' : '立即发布'}
                        </button>
                        <button
                          type="button"
                          onClick={() => setScheduleTarget(item)}
                          className="inline-flex items-center gap-1 rounded-lg border border-sky-200 px-2.5 py-1 text-xs font-medium text-sky-700 hover:bg-sky-50 dark:border-sky-900/50 dark:text-sky-300"
                        >
                          <CalendarClock className="h-3 w-3" />
                          {item.status === 'SCHEDULED' ? '调整定时' : '定时发布'}
                        </button>
                      </>
                    )}

                    {item.status === 'SCHEDULED' && (
                      <button
                        type="button"
                        onClick={() =>
                          setConfirmAction({ kind: 'cancel-schedule', item })
                        }
                        className="inline-flex items-center gap-1 rounded-lg border border-amber-200 px-2.5 py-1 text-xs font-medium text-amber-700 hover:bg-amber-50 dark:border-amber-900/50 dark:text-amber-300"
                      >
                        <CalendarX2 className="h-3 w-3" />
                        取消定时
                      </button>
                    )}

                    {(item.status === 'PUBLISHED' ||
                      item.status === 'ARCHIVED') && (
                      <button
                        type="button"
                        onClick={() => setStatsTarget(item)}
                        className="inline-flex items-center gap-1 rounded-lg border border-slate-200 px-2.5 py-1 text-xs font-medium text-slate-700 hover:bg-slate-50 dark:border-slate-700 dark:text-slate-200 dark:hover:bg-slate-800"
                      >
                        <BarChart2 className="h-3 w-3" />
                        已读统计
                      </button>
                    )}

                    {item.status === 'PUBLISHED' && (
                      <button
                        type="button"
                        onClick={() =>
                          setConfirmAction({ kind: 'archive', item })
                        }
                        className="inline-flex items-center gap-1 rounded-lg border border-amber-200 px-2.5 py-1 text-xs font-medium text-amber-700 hover:bg-amber-50 dark:border-amber-900/50 dark:text-amber-300"
                      >
                        <Archive className="h-3 w-3" />
                        归档
                      </button>
                    )}

                    {item.status !== 'PUBLISHED' && (
                      <button
                        type="button"
                        onClick={() =>
                          setConfirmAction({ kind: 'delete', item })
                        }
                        className="inline-flex items-center gap-1 rounded-lg border border-rose-200 px-2.5 py-1 text-xs font-medium text-rose-600 hover:bg-rose-50 dark:border-rose-900/50 dark:text-rose-400"
                      >
                        <Trash2 className="h-3 w-3" />
                        删除
                      </button>
                    )}
                  </div>
                </div>
              </div>
            );
          })}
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

      {/* 新建 / 编辑公告弹窗 */}
      {formModal &&
        createPortal(
          <div
            className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/50 p-4 backdrop-blur-xs"
            role="dialog"
            aria-modal="true"
            aria-label={formModal.kind === 'create' ? '新建公告' : '编辑公告'}
            onClick={() => !formSaving && setFormModal(null)}
          >
            <div
              className="flex max-h-[92vh] w-full max-w-3xl flex-col rounded-xl border border-slate-200 bg-white shadow-xl dark:border-slate-700 dark:bg-slate-900"
              onClick={(e) => e.stopPropagation()}
            >
              <div className="flex items-start justify-between gap-3 border-b border-slate-200 px-6 py-4 dark:border-slate-800">
                <div>
                  <h2 className="text-base font-semibold text-slate-900 dark:text-slate-100">
                    {formModal.kind === 'create' ? '新建公告' : '编辑公告'}
                  </h2>
                  <p className="mt-0.5 text-xs text-slate-500">
                    {formModal.kind === 'create'
                      ? '新建后默认处于草稿态，可继续调整排期或立即发布。'
                      : '编辑保留公告当前状态与已发布时间戳。'}
                  </p>
                </div>
                <button
                  type="button"
                  onClick={() => setFormModal(null)}
                  disabled={formSaving}
                  aria-label="关闭公告弹窗"
                  className="rounded-lg p-1 text-slate-400 hover:bg-slate-100 dark:hover:bg-slate-800"
                >
                  <X className="h-4 w-4" />
                </button>
              </div>

              <form
                onSubmit={handleFormSubmit}
                className="min-h-0 flex-1 space-y-4 overflow-y-auto px-6 py-5"
              >
                <div>
                  <label
                    htmlFor="announcement-title-input"
                    className="mb-1.5 block text-xs font-medium text-slate-600 dark:text-slate-300"
                  >
                    公告标题（2–120 字符）
                  </label>
                  <input
                    id="announcement-title-input"
                    type="text"
                    value={titleInput}
                    onChange={(e) => setTitleInput(e.target.value)}
                    maxLength={120}
                    placeholder="请输入公告标题"
                    className="w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm outline-none focus:border-brand-500 dark:border-slate-700 dark:bg-slate-800"
                  />
                </div>

                <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                  <div>
                    <label
                      htmlFor="announcement-level-select"
                      className="mb-1.5 block text-xs font-medium text-slate-600 dark:text-slate-300"
                    >
                      公告级别
                    </label>
                    <select
                      id="announcement-level-select"
                      value={levelInput}
                      onChange={(e) =>
                        handleLevelChange(e.target.value as AnnouncementLevel)
                      }
                      className="w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm dark:border-slate-700 dark:bg-slate-800"
                    >
                      <option value="NORMAL">常规公告（NORMAL）</option>
                      <option value="IMPORTANT">重要公告（IMPORTANT）</option>
                    </select>
                  </div>

                  <div className="flex items-end">
                    <label className="flex w-full items-center gap-2 rounded-lg border border-slate-200 px-3 py-2 text-xs text-slate-700 dark:border-slate-800 dark:text-slate-300">
                      <input
                        id="announcement-pinned-checkbox"
                        type="checkbox"
                        checked={pinnedInput}
                        onChange={(e) => setPinnedInput(e.target.checked)}
                        className="h-4 w-4 rounded border-slate-300 text-brand-600"
                      />
                      <span>置顶横幅展示</span>
                    </label>
                  </div>
                </div>

                {/* 强制弹窗策略区 */}
                <div className="space-y-3 rounded-xl border border-slate-200 bg-slate-50/70 p-3.5 dark:border-slate-800 dark:bg-slate-800/30">
                  <label className="flex items-start gap-2 text-xs text-slate-700 dark:text-slate-300">
                    <input
                      id="announcement-force-popup-checkbox"
                      type="checkbox"
                      checked={forcePopupInput}
                      disabled={levelInput !== 'IMPORTANT'}
                      onChange={(e) => setForcePopupInput(e.target.checked)}
                      className="mt-0.5 h-4 w-4 rounded border-slate-300 text-brand-600 disabled:cursor-not-allowed"
                    />
                    <span>
                      开启全站强制弹窗推送（forcePopup）
                      <span className="mt-0.5 block text-[11px] text-slate-400">
                        仅重要公告（IMPORTANT）支持开启；发布时将经 SSE 实时推送给全部在线用户并要求确认。
                      </span>
                    </span>
                  </label>

                  {levelInput === 'IMPORTANT' && forcePopupInput && (
                    <div>
                      <label
                        htmlFor="announcement-popup-expires"
                        className="mb-1 block text-xs font-medium text-slate-600 dark:text-slate-300"
                      >
                        弹窗有效截止时间（选填，须晚于当前及定时发布时间）
                      </label>
                      <input
                        id="announcement-popup-expires"
                        type="datetime-local"
                        value={popupExpiresInput}
                        onChange={(e) => setPopupExpiresInput(e.target.value)}
                        className="w-full rounded-lg border border-slate-300 bg-white px-3 py-1.5 text-sm dark:border-slate-700 dark:bg-slate-800"
                      />
                      {formModal.kind === 'edit' &&
                        formModal.item.popupExpiresAt && (
                          <p className="mt-1 text-[11px] text-slate-400">
                            如不填写则保留原有效期配置；可重新选择新的未来截止时间。
                          </p>
                        )}
                    </div>
                  )}
                </div>

                <div>
                  <span className="mb-1.5 block text-xs font-medium text-slate-600 dark:text-slate-300">
                    Markdown 正文（必填，≤ 20,000 字符）
                  </span>
                  <MarkdownEditor
                    value={contentInput}
                    onChange={setContentInput}
                    minRows={10}
                    placeholder="输入公告正文内容（支持 Markdown 排版与图片拖拽上传）…"
                  />
                </div>

                {formError && (
                  <p className="text-xs text-rose-600 dark:text-rose-400">
                    {formError}
                  </p>
                )}

                <div className="flex justify-end gap-2 pt-2">
                  <button
                    type="button"
                    onClick={() => setFormModal(null)}
                    disabled={formSaving}
                    className="rounded-lg border border-slate-300 px-4 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50 dark:border-slate-600 dark:text-slate-200"
                  >
                    取消
                  </button>
                  <button
                    type="submit"
                    disabled={formSaving}
                    className="rounded-lg bg-brand-600 px-4 py-2 text-sm font-medium text-white hover:bg-brand-700 disabled:opacity-50"
                  >
                    {formSaving ? '保存中…' : '保存公告'}
                  </button>
                </div>
              </form>
            </div>
          </div>,
          document.body,
        )}

      {/* 定时发布排期弹窗 */}
      {scheduleTarget &&
        createPortal(
          <div
            className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/50 p-4 backdrop-blur-xs"
            role="dialog"
            aria-modal="true"
            aria-label="设置定时发布"
            onClick={() =>
              !scheduleMutation.isPending && setScheduleTarget(null)
            }
          >
            <div
              className="w-full max-w-md rounded-xl border border-slate-200 bg-white p-6 shadow-xl dark:border-slate-700 dark:bg-slate-900"
              onClick={(e) => e.stopPropagation()}
            >
              <div className="flex items-start justify-between gap-3">
                <div>
                  <h2 className="text-base font-semibold text-slate-900 dark:text-slate-100">
                    设置定时发布时间
                  </h2>
                  <p className="mt-0.5 text-xs text-slate-500">
                    公告：{scheduleTarget.title}
                  </p>
                </div>
                <button
                  type="button"
                  onClick={() => setScheduleTarget(null)}
                  disabled={scheduleMutation.isPending}
                  aria-label="关闭定时弹窗"
                  className="rounded-lg p-1 text-slate-400 hover:bg-slate-100 dark:hover:bg-slate-800"
                >
                  <X className="h-4 w-4" />
                </button>
              </div>

              <form onSubmit={handleScheduleSubmit} className="mt-4 space-y-4">
                <div>
                  <label
                    htmlFor="announcement-schedule-at"
                    className="mb-1.5 block text-xs font-medium text-slate-600 dark:text-slate-300"
                  >
                    定时发布时间（须晚于当前 30 秒以上）
                  </label>
                  <input
                    id="announcement-schedule-at"
                    type="datetime-local"
                    value={scheduleAtInput}
                    onChange={(e) => setScheduleAtInput(e.target.value)}
                    className="w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm dark:border-slate-700 dark:bg-slate-800"
                  />
                </div>

                {scheduleError && (
                  <p className="text-xs text-rose-600 dark:text-rose-400">
                    {scheduleError}
                  </p>
                )}

                <div className="flex justify-end gap-2">
                  <button
                    type="button"
                    onClick={() => setScheduleTarget(null)}
                    disabled={scheduleMutation.isPending}
                    className="rounded-lg border border-slate-300 px-4 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50 dark:border-slate-600 dark:text-slate-200"
                  >
                    取消
                  </button>
                  <button
                    type="submit"
                    disabled={scheduleMutation.isPending}
                    className="rounded-lg bg-brand-600 px-4 py-2 text-sm font-medium text-white hover:bg-brand-700 disabled:opacity-50"
                  >
                    {scheduleMutation.isPending ? '提交中…' : '确认排期'}
                  </button>
                </div>
              </form>
            </div>
          </div>,
          document.body,
        )}

      {/* 已读与强制弹窗确认统计弹窗 */}
      {statsTarget &&
        createPortal(
          <div
            className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/50 p-4 backdrop-blur-xs"
            role="dialog"
            aria-modal="true"
            aria-label="公告已读统计"
            onClick={() => setStatsTarget(null)}
          >
            <div
              className="w-full max-w-md rounded-xl border border-slate-200 bg-white p-6 shadow-xl dark:border-slate-700 dark:bg-slate-900"
              onClick={(e) => e.stopPropagation()}
            >
              <div className="flex items-start justify-between gap-3">
                <div>
                  <h2 className="text-base font-semibold text-slate-900 dark:text-slate-100">
                    公告阅读与弹窗确认统计
                  </h2>
                  <p className="mt-0.5 text-xs text-slate-500">
                    {statsTarget.title}
                  </p>
                </div>
                <button
                  type="button"
                  onClick={() => setStatsTarget(null)}
                  aria-label="关闭统计弹窗"
                  className="rounded-lg p-1 text-slate-400 hover:bg-slate-100 dark:hover:bg-slate-800"
                >
                  <X className="h-4 w-4" />
                </button>
              </div>

              <div className="mt-5">
                {statsQuery.isLoading ? (
                  <ListSkeleton rows={2} />
                ) : statsQuery.isError || !statsQuery.data ? (
                  <ErrorState
                    message="加载阅读统计失败"
                    onRetry={() => void statsQuery.refetch()}
                  />
                ) : (
                  <div className="grid grid-cols-2 gap-3">
                    <div className="rounded-xl border border-slate-200 bg-slate-50 p-4 text-center dark:border-slate-800 dark:bg-slate-800/40">
                      <p className="text-xs text-slate-500">已读用户数</p>
                      <p className="mt-1 text-2xl font-bold text-slate-900 dark:text-slate-100">
                        {Number(statsQuery.data.readCount).toLocaleString()}
                      </p>
                    </div>
                    <div className="rounded-xl border border-slate-200 bg-slate-50 p-4 text-center dark:border-slate-800 dark:bg-slate-800/40">
                      <p className="text-xs text-slate-500">已确认强制弹窗</p>
                      <p className="mt-1 text-2xl font-bold text-brand-600 dark:text-brand-400">
                        {Number(
                          statsQuery.data.acknowledgedCount,
                        ).toLocaleString()}
                      </p>
                    </div>
                  </div>
                )}
              </div>

              <div className="mt-5 flex justify-end">
                <button
                  type="button"
                  onClick={() => setStatsTarget(null)}
                  className="rounded-lg bg-slate-900 px-4 py-2 text-sm font-medium text-white dark:bg-slate-100 dark:text-slate-900"
                >
                  关闭
                </button>
              </div>
            </div>
          </div>,
          document.body,
        )}

      {/* 状态流转 / 删除确认弹窗 */}
      <ConfirmDialog
        open={Boolean(confirmAction)}
        danger={
          confirmAction?.kind === 'delete' || confirmAction?.kind === 'archive'
        }
        title={
          confirmAction?.kind === 'publish'
            ? `确认立即发布「${confirmAction.item.title}」`
            : confirmAction?.kind === 'cancel-schedule'
              ? `确认撤销「${confirmAction.item.title}」定时发布`
              : confirmAction?.kind === 'archive'
                ? `确认归档「${confirmAction.item.title}」`
                : confirmAction
                  ? `确认删除公告「${confirmAction.item.title}」`
                  : ''
        }
        description={
          confirmAction?.kind === 'publish'
            ? '发布后全体用户可在公告页查看；若开启强制弹窗将立即推送给在线用户。'
            : confirmAction?.kind === 'cancel-schedule'
              ? '取消定时后公告将退回草稿箱并清空原排期时间。'
              : confirmAction?.kind === 'archive'
                ? '归档后该公告将从前台下线（后续仍可重新发布）。'
                : '逻辑删除后公告将从后台列表中移除。'
        }
        confirmText="确认执行"
        loading={lifecycleMutation.isPending}
        onConfirm={() =>
          confirmAction && lifecycleMutation.mutate(confirmAction)
        }
        onCancel={() => setConfirmAction(null)}
      />
    </div>
  );
}
