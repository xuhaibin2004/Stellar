import { useEffect, useState } from 'react';
import { createPortal } from 'react-dom';
import { Link, useSearchParams } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  AlertTriangle,
  Award,
  Ban,
  CheckCircle2,
  MessageSquareOff,
  Search,
  Shield,
  ShieldAlert,
  ShieldCheck,
  UserCheck,
  UserX,
  X,
} from 'lucide-react';
import {
  adjustAdminUserReputation,
  banAdminUser,
  changeAdminUserRole,
  disableAdminUser,
  enableAdminUser,
  listAdminUsers,
  muteAdminUser,
  unbanAdminUser,
  unmuteAdminUser,
} from '@/api/adminUser';
import { UserBadgeModal } from '@/components/admin/UserBadgeModal';
import { UserSecurityDrawer } from '@/components/admin/UserSecurityDrawer';
import { ConfirmDialog } from '@/components/common/ConfirmDialog';
import { EmptyState } from '@/components/common/EmptyState';
import { ErrorState, ListSkeleton } from '@/components/common/LoadingSkeleton';
import { Pagination } from '@/components/content/Pagination';
import { useAuthStore } from '@/stores/authStore';
import type {
  AdminReputationAdjustResponse,
  AdminUserItem,
  AdminUserStatusQuery,
} from '@/types/admin';
import type { UserRole } from '@/types/auth';
import {
  ADMIN_USER_STATUS_META,
  REPUTATION_LEVEL_LABELS,
  USER_ROLE_META,
  isActivelyMuted,
} from '@/utils/adminLabels';
import { formatDateTime } from '@/utils/format';
import { cn } from '@/utils/cn';
import { toast } from 'sonner';

const STATUS_OPTIONS: { value: AdminUserStatusQuery; label: string }[] = [
  { value: 'ALL', label: '全部状态' },
  { value: 'ACTIVE', label: '正常（含禁言）' },
  { value: 'BANNED', label: '封禁中' },
  { value: 'DISABLED', label: '已停用' },
];

type UserModalState =
  | { kind: 'ban'; user: AdminUserItem }
  | { kind: 'mute'; user: AdminUserItem }
  | { kind: 'role'; user: AdminUserItem }
  | { kind: 'disable'; user: AdminUserItem }
  | { kind: 'reputation'; user: AdminUserItem }
  | null;

type QuickConfirmState =
  | { kind: 'unban'; user: AdminUserItem }
  | { kind: 'unmute'; user: AdminUserItem }
  | { kind: 'enable'; user: AdminUserItem }
  | null;

function parseStatusParam(raw: string | null): AdminUserStatusQuery {
  if (raw === 'ACTIVE' || raw === 'BANNED' || raw === 'DISABLED') {
    return raw;
  }
  return 'ALL';
}

/** 后台用户治理与安全运维：/admin/users（MODERATOR + ADMIN）。 */
export function AdminUsersPage() {
  const queryClient = useQueryClient();
  const currentUser = useAuthStore((state) => state.user);
  const [searchParams, setSearchParams] = useSearchParams();

  const initialStatus = parseStatusParam(searchParams.get('status'));
  const initialKeyword = searchParams.get('keyword') ?? '';
  const noticeParam = searchParams.get('notice');

  const [status, setStatus] = useState<AdminUserStatusQuery>(initialStatus);
  const [keywordInput, setKeywordInput] = useState(initialKeyword);
  const [keyword, setKeyword] = useState(initialKeyword);
  const [page, setPage] = useState(1);

  const [modal, setModal] = useState<UserModalState>(null);
  const [quickConfirm, setQuickConfirm] = useState<QuickConfirmState>(null);
  const [securityUser, setSecurityUser] = useState<AdminUserItem | null>(null);
  const [badgeUser, setBadgeUser] = useState<AdminUserItem | null>(null);
  const [repResult, setRepResult] =
    useState<AdminReputationAdjustResponse | null>(null);

  // 弹窗表单状态
  const [daysInput, setDaysInput] = useState('');
  const [reasonInput, setReasonInput] = useState('');
  const [targetRole, setTargetRole] = useState<UserRole>('USER');
  const [deltaInput, setDeltaInput] = useState('');
  const [formError, setFormError] = useState('');

  useEffect(() => {
    setStatus(parseStatusParam(searchParams.get('status')));
    const kw = searchParams.get('keyword') ?? '';
    setKeyword(kw);
    setKeywordInput(kw);
  }, [searchParams]);

  useEffect(() => {
    if (!modal) return;
    setDaysInput(modal.kind === 'mute' ? '7' : '');
    setReasonInput('');
    setTargetRole(modal.user.role);
    setDeltaInput('');
    setFormError('');
    setRepResult(null);
  }, [modal]);

  const usersQuery = useQuery({
    queryKey: ['admin-users', keyword, status, page],
    queryFn: () => listAdminUsers({ keyword, status, page, pageSize: 10 }),
  });

  const invalidate = () => {
    void queryClient.invalidateQueries({ queryKey: ['admin-users'] });
  };

  const banMutation = useMutation({
    mutationFn: ({
      id,
      days,
      reason,
    }: {
      id: string;
      days: number | null;
      reason: string;
    }) => banAdminUser(id, { days, reason }),
    onSuccess: () => {
      toast.success('已封禁该用户');
      setModal(null);
      invalidate();
    },
    onError: (err: Error) => toast.error(err.message || '封禁失败'),
  });

  const muteMutation = useMutation({
    mutationFn: ({
      id,
      days,
      reason,
    }: {
      id: string;
      days: number;
      reason: string;
    }) => muteAdminUser(id, { days, reason }),
    onSuccess: () => {
      toast.success('已设置禁言');
      setModal(null);
      invalidate();
    },
    onError: (err: Error) => toast.error(err.message || '禁言失败'),
  });

  const roleMutation = useMutation({
    mutationFn: ({
      id,
      role,
      reason,
    }: {
      id: string;
      role: UserRole;
      reason: string;
    }) => changeAdminUserRole(id, { role, reason }),
    onSuccess: () => {
      toast.success('用户角色已更新并强制其下线');
      setModal(null);
      invalidate();
    },
    onError: (err: Error) => setFormError(err.message || '修改角色失败'),
  });

  const disableMutation = useMutation({
    mutationFn: ({ id, reason }: { id: string; reason: string }) =>
      disableAdminUser(id, { reason }),
    onSuccess: () => {
      toast.success('账号已停用');
      setModal(null);
      invalidate();
    },
    onError: (err: Error) => toast.error(err.message || '停用失败'),
  });

  const reputationMutation = useMutation({
    mutationFn: ({
      id,
      delta,
      reason,
    }: {
      id: string;
      delta: number;
      reason: string;
    }) => adjustAdminUserReputation(id, { delta, reason }),
    onSuccess: (res) => {
      setRepResult(res);
      toast.success('声望调整已完成');
      invalidate();
    },
    onError: (err: Error) => setFormError(err.message || '调分失败'),
  });

  const quickMutation = useMutation({
    mutationFn: async (state: NonNullable<QuickConfirmState>) => {
      if (state.kind === 'unban') return unbanAdminUser(state.user.id);
      if (state.kind === 'unmute') return unmuteAdminUser(state.user.id);
      return enableAdminUser(state.user.id);
    },
    onSuccess: (_, vars) => {
      const msg =
        vars.kind === 'unban'
          ? '已解封用户'
          : vars.kind === 'unmute'
            ? '已解除禁言'
            : '账号已恢复启用';
      toast.success(msg);
      setQuickConfirm(null);
      invalidate();
    },
    onError: (err: Error) => toast.error(err.message || '操作失败'),
  });

  const isAdmin = currentUser?.role === 'ADMIN';
  const items = usersQuery.data?.list ?? [];

  const handleModalSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    if (!modal) return;
    const reason = reasonInput.trim();
    if (!reason || reason.length > 255) {
      setFormError('操作原因须为 1–255 个字符');
      return;
    }

    if (modal.kind === 'ban') {
      const rawDays = daysInput.trim();
      let days: number | null = null;
      if (rawDays !== '') {
        const parsed = Number(rawDays);
        if (!Number.isInteger(parsed) || parsed < 1 || parsed > 3650) {
          setFormError('封禁天数须为 1–3650 整数，或留空表示永久封禁');
          return;
        }
        days = parsed;
      }
      setFormError('');
      banMutation.mutate({ id: modal.user.id, days, reason });
      return;
    }

    if (modal.kind === 'mute') {
      const parsed = Number(daysInput.trim());
      if (!Number.isInteger(parsed) || parsed < 1 || parsed > 365) {
        setFormError('禁言天数须为 1–365 整数');
        return;
      }
      setFormError('');
      muteMutation.mutate({ id: modal.user.id, days: parsed, reason });
      return;
    }

    if (modal.kind === 'role') {
      setFormError('');
      roleMutation.mutate({ id: modal.user.id, role: targetRole, reason });
      return;
    }

    if (modal.kind === 'disable') {
      setFormError('');
      disableMutation.mutate({ id: modal.user.id, reason });
      return;
    }

    if (modal.kind === 'reputation') {
      const delta = Number(deltaInput.trim());
      if (
        !Number.isInteger(delta) ||
        delta === 0 ||
        delta < -10000 ||
        delta > 10000
      ) {
        setFormError('调分值须为 -10000 ~ 10000 的非零整数');
        return;
      }
      setFormError('');
      reputationMutation.mutate({ id: modal.user.id, delta, reason });
    }
  };

  const modalSubmitting =
    banMutation.isPending ||
    muteMutation.isPending ||
    roleMutation.isPending ||
    disableMutation.isPending ||
    reputationMutation.isPending;

  return (
    <div className="space-y-5">
      <div>
        <h1 className="text-xl font-semibold text-slate-900 dark:text-slate-100">
          用户治理与账号运维
        </h1>
        <p className="mt-1 text-xs text-slate-500 dark:text-slate-400">
          严格零 PII 列表（不含邮箱与手机号）；版主可处罚普通用户，管理员额外支持角色升降、停用/启用、声望调分与 2FA/强退运维。
        </p>
      </div>

      {noticeParam === 'muted' && (
        <div className="flex items-center gap-2 rounded-xl border border-amber-200 bg-amber-50 px-4 py-2.5 text-xs text-amber-800 dark:border-amber-900/60 dark:bg-amber-950/40 dark:text-amber-300">
          <MessageSquareOff className="h-4 w-4 shrink-0" />
          已定位至「正常（含禁言）」状态，请在下方列表中查看带「禁言中」徽章的账号。
        </div>
      )}

      {/* 搜索 + 状态筛选 */}
      <form
        onSubmit={(e) => {
          e.preventDefault();
          const trimmed = keywordInput.trim();
          setKeyword(trimmed);
          setPage(1);
          setSearchParams((prev) => {
            const next = new URLSearchParams(prev);
            if (trimmed) next.set('keyword', trimmed);
            else next.delete('keyword');
            return next;
          });
        }}
        className="flex flex-wrap items-center justify-between gap-3"
      >
        <div className="flex flex-wrap gap-1.5">
          {STATUS_OPTIONS.map((opt) => (
            <button
              key={opt.value}
              type="button"
              onClick={() => {
                setStatus(opt.value);
                setPage(1);
                setSearchParams((prev) => {
                  const next = new URLSearchParams(prev);
                  if (opt.value === 'ALL') next.delete('status');
                  else next.set('status', opt.value);
                  next.delete('notice');
                  return next;
                });
              }}
              className={cn(
                'rounded-lg px-3 py-1.5 text-sm font-medium transition',
                status === opt.value
                  ? 'bg-brand-600 text-white'
                  : 'bg-white text-slate-600 ring-1 ring-slate-200 hover:bg-slate-50 dark:bg-slate-900 dark:text-slate-300 dark:ring-slate-700',
              )}
            >
              {opt.label}
            </button>
          ))}
        </div>

        <div className="flex items-center gap-2">
          <div className="relative">
            <Search className="pointer-events-none absolute top-1/2 left-2.5 h-4 w-4 -translate-y-1/2 text-slate-400" />
            <input
              type="text"
              value={keywordInput}
              onChange={(e) => setKeywordInput(e.target.value)}
              placeholder="搜索用户名或昵称…"
              className="w-52 rounded-lg border border-slate-300 bg-white py-1.5 pr-3 pl-8 text-sm outline-none focus:border-brand-500 dark:border-slate-700 dark:bg-slate-900"
            />
          </div>
          <button
            type="submit"
            className="rounded-lg bg-brand-600 px-3.5 py-1.5 text-sm font-medium text-white hover:bg-brand-700"
          >
            搜索
          </button>
        </div>
      </form>

      {/* 用户列表 */}
      {usersQuery.isLoading ? (
        <ListSkeleton rows={5} />
      ) : usersQuery.isError ? (
        <ErrorState
          message={
            usersQuery.error instanceof Error
              ? usersQuery.error.message
              : '加载用户列表失败'
          }
          onRetry={() => void usersQuery.refetch()}
        />
      ) : items.length === 0 ? (
        <EmptyState
          title="没有符合条件的用户"
          description="请尝试调整搜索关键词或账号状态。"
        />
      ) : (
        <div className="overflow-hidden rounded-xl border border-slate-200 bg-white dark:border-slate-800 dark:bg-slate-900">
          <ul className="divide-y divide-slate-100 dark:divide-slate-800">
            {items.map((u) => {
              const roleMeta = USER_ROLE_META[u.role];
              const statusMeta = ADMIN_USER_STATUS_META[u.status];
              const muted = isActivelyMuted(u.mutedUntil);
              const isSelf = currentUser?.id === u.id;
              const canPunish =
                !isSelf &&
                u.role !== 'ADMIN' &&
                (isAdmin || u.role === 'USER');

              return (
                <li
                  key={u.id}
                  className={cn(
                    'flex flex-col gap-3 p-4 lg:flex-row lg:items-center lg:justify-between',
                    noticeParam === 'muted' &&
                      muted &&
                      'bg-amber-50/40 dark:bg-amber-950/20',
                  )}
                >
                  <div className="min-w-0 flex-1 space-y-1.5">
                    <div className="flex flex-wrap items-center gap-2">
                      <Link
                        to={`/users/${u.id}`}
                        target="_blank"
                        rel="noreferrer"
                        className="text-sm font-semibold text-slate-900 hover:text-brand-600 dark:text-slate-100"
                      >
                        {u.nickname}
                      </Link>
                      <span className="text-xs text-slate-400">
                        @{u.username}
                      </span>
                      <span className="font-mono text-xs text-slate-400">
                        #{u.id}
                      </span>
                      <span
                        className={cn(
                          'rounded-full px-2 py-0.5 text-[11px] font-medium',
                          roleMeta.badgeClass,
                        )}
                      >
                        {roleMeta.label}
                      </span>
                      <span
                        className={cn(
                          'rounded-full px-2 py-0.5 text-[11px] font-medium',
                          statusMeta.badgeClass,
                        )}
                      >
                        {statusMeta.label}
                      </span>
                      {muted && (
                        <span className="rounded-full bg-amber-50 px-2 py-0.5 text-[11px] font-medium text-amber-700 dark:bg-amber-950/60 dark:text-amber-300">
                          禁言至 {formatDateTime(u.mutedUntil)}
                        </span>
                      )}
                    </div>

                    <div className="flex flex-wrap items-center gap-x-4 gap-y-1 text-xs text-slate-500 dark:text-slate-400">
                      <span>帖子 {u.postCount}</span>
                      <span>提问 {u.questionCount}</span>
                      <span>回答 {u.answerCount}</span>
                      <span>注册于 {formatDateTime(u.createdAt)}</span>
                      {u.status === 'BANNED' && (
                        <span className="text-rose-600 dark:text-rose-400">
                          {u.bannedUntil
                            ? `封禁至 ${formatDateTime(u.bannedUntil)}`
                            : '永久封禁'}
                        </span>
                      )}
                    </div>

                    {u.punishReason && (
                      <p className="text-xs text-rose-600 dark:text-rose-400">
                        处罚/停用原因：{u.punishReason}
                      </p>
                    )}
                  </div>

                  {/* 操作按钮区 */}
                  <div className="flex flex-wrap items-center gap-1.5">
                    {canPunish && u.status !== 'BANNED' && (
                      <button
                        type="button"
                        onClick={() => setModal({ kind: 'ban', user: u })}
                        className="inline-flex items-center gap-1 rounded-lg border border-rose-200 px-2.5 py-1 text-xs font-medium text-rose-600 hover:bg-rose-50 dark:border-rose-900/50 dark:text-rose-400"
                      >
                        <Ban className="h-3 w-3" />
                        封禁
                      </button>
                    )}
                    {canPunish && u.status === 'BANNED' && (
                      <button
                        type="button"
                        onClick={() =>
                          setQuickConfirm({ kind: 'unban', user: u })
                        }
                        className="inline-flex items-center gap-1 rounded-lg border border-emerald-300 px-2.5 py-1 text-xs font-medium text-emerald-700 hover:bg-emerald-50 dark:border-emerald-800 dark:text-emerald-300"
                      >
                        <CheckCircle2 className="h-3 w-3" />
                        解封
                      </button>
                    )}
                    {canPunish && u.status === 'ACTIVE' && (
                      <button
                        type="button"
                        onClick={() => setModal({ kind: 'mute', user: u })}
                        className="inline-flex items-center gap-1 rounded-lg border border-amber-200 px-2.5 py-1 text-xs font-medium text-amber-700 hover:bg-amber-50 dark:border-amber-900/50 dark:text-amber-300"
                      >
                        <MessageSquareOff className="h-3 w-3" />
                        禁言
                      </button>
                    )}
                    {canPunish && muted && (
                      <button
                        type="button"
                        onClick={() =>
                          setQuickConfirm({ kind: 'unmute', user: u })
                        }
                        className="inline-flex items-center gap-1 rounded-lg border border-slate-300 px-2.5 py-1 text-xs font-medium text-slate-700 hover:bg-slate-50 dark:border-slate-700 dark:text-slate-200"
                      >
                        解除禁言
                      </button>
                    )}

                    {/* ADMIN 专属动作 */}
                    {isAdmin && !isSelf && (
                      <>
                        {u.status === 'ACTIVE' && (
                          <button
                            type="button"
                            onClick={() => setModal({ kind: 'role', user: u })}
                            className="inline-flex items-center gap-1 rounded-lg border border-slate-200 px-2.5 py-1 text-xs font-medium text-slate-700 hover:bg-slate-50 dark:border-slate-700 dark:text-slate-200 dark:hover:bg-slate-800"
                          >
                            <Shield className="h-3 w-3" />
                            改角色
                          </button>
                        )}
                        <button
                          type="button"
                          onClick={() =>
                            setModal({ kind: 'reputation', user: u })
                          }
                          className="inline-flex items-center gap-1 rounded-lg border border-slate-200 px-2.5 py-1 text-xs font-medium text-slate-700 hover:bg-slate-50 dark:border-slate-700 dark:text-slate-200 dark:hover:bg-slate-800"
                        >
                          <Award className="h-3 w-3" />
                          调分
                        </button>
                        {u.role !== 'ADMIN' && u.status !== 'DISABLED' && (
                          <button
                            type="button"
                            onClick={() =>
                              setModal({ kind: 'disable', user: u })
                            }
                            className="inline-flex items-center gap-1 rounded-lg border border-slate-300 px-2.5 py-1 text-xs font-medium text-slate-600 hover:bg-slate-100 dark:border-slate-700 dark:text-slate-300"
                          >
                            <UserX className="h-3 w-3" />
                            停用
                          </button>
                        )}
                        {u.status === 'DISABLED' && (
                          <button
                            type="button"
                            onClick={() =>
                              setQuickConfirm({ kind: 'enable', user: u })
                            }
                            className="inline-flex items-center gap-1 rounded-lg border border-emerald-300 px-2.5 py-1 text-xs font-medium text-emerald-700 hover:bg-emerald-50 dark:border-emerald-800 dark:text-emerald-300"
                          >
                            <UserCheck className="h-3 w-3" />
                            启用
                          </button>
                        )}
                      </>
                    )}

                    {isAdmin && (
                      <>
                        <button
                          type="button"
                          onClick={() => setBadgeUser(u)}
                          className="inline-flex items-center gap-1 rounded-lg border border-amber-200 bg-amber-50 px-2.5 py-1 text-xs font-medium text-amber-700 hover:bg-amber-100 dark:border-amber-900/50 dark:bg-amber-950/40 dark:text-amber-300"
                        >
                          <Award className="h-3 w-3" />
                          颁撤徽章
                        </button>
                        <button
                          type="button"
                          onClick={() => setSecurityUser(u)}
                          className="inline-flex items-center gap-1 rounded-lg border border-violet-200 bg-violet-50 px-2.5 py-1 text-xs font-medium text-violet-700 hover:bg-violet-100 dark:border-violet-900/50 dark:bg-violet-950/40 dark:text-violet-300"
                        >
                          <ShieldCheck className="h-3 w-3" />
                          安全运维
                        </button>
                      </>
                    )}
                  </div>
                </li>
              );
            })}
          </ul>
        </div>
      )}

      {usersQuery.data && (
        <Pagination
          page={usersQuery.data.page}
          pageSize={usersQuery.data.pageSize}
          total={usersQuery.data.total}
          onChange={setPage}
        />
      )}

      {/* 处罚 / 改角色 / 停用 / 调分表单弹窗 */}
      {modal &&
        createPortal(
          <div
            className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/50 p-4 backdrop-blur-xs"
            role="dialog"
            aria-modal="true"
            aria-label="用户管理操作"
            onClick={() => !modalSubmitting && setModal(null)}
          >
            <div
              className="w-full max-w-md rounded-xl border border-slate-200 bg-white p-6 shadow-xl dark:border-slate-700 dark:bg-slate-900"
              onClick={(e) => e.stopPropagation()}
            >
              <div className="flex items-start justify-between gap-4">
                <div>
                  <h2 className="text-base font-semibold text-slate-900 dark:text-slate-100">
                    {modal.kind === 'ban'
                      ? '封禁用户'
                      : modal.kind === 'mute'
                        ? '禁言用户'
                        : modal.kind === 'role'
                          ? '调整用户角色'
                          : modal.kind === 'disable'
                            ? '停用账号'
                            : '人工调整声望'}
                  </h2>
                  <p className="mt-0.5 text-xs text-slate-500">
                    目标：{modal.user.nickname}（@{modal.user.username}）
                  </p>
                </div>
                <button
                  type="button"
                  onClick={() => setModal(null)}
                  disabled={modalSubmitting}
                  aria-label="关闭"
                  className="rounded-lg p-1 text-slate-400 hover:bg-slate-100 dark:hover:bg-slate-800"
                >
                  <X className="h-4 w-4" />
                </button>
              </div>

              {repResult ? (
                <div className="mt-4 space-y-3 text-sm">
                  <div className="rounded-xl border border-emerald-200 bg-emerald-50 p-4 dark:border-emerald-900/50 dark:bg-emerald-950/30">
                    <p className="font-semibold text-emerald-800 dark:text-emerald-200">
                      声望调分结果已生效
                    </p>
                    <p className="mt-2 text-xs text-emerald-700 dark:text-emerald-300">
                      调整前后：{repResult.previousReputation} →{' '}
                      {repResult.currentReputation}（实际生效{' '}
                      {repResult.appliedDelta > 0
                        ? `+${repResult.appliedDelta}`
                        : repResult.appliedDelta}
                      ，名义值{' '}
                      {repResult.nominalDelta > 0
                        ? `+${repResult.nominalDelta}`
                        : repResult.nominalDelta}
                      ）
                    </p>
                    <p className="mt-1 text-xs text-emerald-700 dark:text-emerald-300">
                      当前等级：
                      {REPUTATION_LEVEL_LABELS[repResult.currentLevel] ??
                        repResult.currentLevel}
                    </p>
                  </div>
                  <div className="flex justify-end">
                    <button
                      type="button"
                      onClick={() => setModal(null)}
                      className="rounded-lg bg-brand-600 px-4 py-2 text-sm font-medium text-white hover:bg-brand-700"
                    >
                      完成
                    </button>
                  </div>
                </div>
              ) : (
                <form onSubmit={handleModalSubmit} className="mt-4 space-y-4">
                  {modal.kind === 'role' && (
                    <>
                      <div className="flex items-start gap-2 rounded-lg border border-amber-200 bg-amber-50 p-3 text-xs text-amber-800 dark:border-amber-900/60 dark:bg-amber-950/40 dark:text-amber-300">
                        <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0" />
                        角色变更后，该用户将被强制下线并吊销所有刷新令牌，需重新登录生效。
                      </div>
                      <div>
                        <label className="mb-1.5 block text-xs font-medium text-slate-600 dark:text-slate-300">
                          目标角色
                        </label>
                        <select
                          aria-label="目标角色"
                          value={targetRole}
                          onChange={(e) =>
                            setTargetRole(e.target.value as UserRole)
                          }
                          className="w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm dark:border-slate-700 dark:bg-slate-800"
                        >
                          <option value="USER">普通用户（USER）</option>
                          <option value="MODERATOR">版主（MODERATOR）</option>
                          <option value="ADMIN">管理员（ADMIN）</option>
                        </select>
                      </div>
                    </>
                  )}

                  {(modal.kind === 'ban' || modal.kind === 'mute') && (
                    <div>
                      <label className="mb-1.5 block text-xs font-medium text-slate-600 dark:text-slate-300">
                        {modal.kind === 'ban'
                          ? '封禁天数（1–3650，留空表示永久封禁）'
                          : '禁言天数（必填 1–365）'}
                      </label>
                      <input
                        type="number"
                        value={daysInput}
                        onChange={(e) => setDaysInput(e.target.value)}
                        min={1}
                        max={modal.kind === 'ban' ? 3650 : 365}
                        placeholder={
                          modal.kind === 'ban' ? '留空表示永久' : '如 7'
                        }
                        className="w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm dark:border-slate-700 dark:bg-slate-800"
                      />
                    </div>
                  )}

                  {modal.kind === 'reputation' && (
                    <div>
                      <label className="mb-1.5 block text-xs font-medium text-slate-600 dark:text-slate-300">
                        声望增减值（-10000 ~ 10000，非零整数；扣减以 0 为下限）
                      </label>
                      <input
                        type="number"
                        value={deltaInput}
                        onChange={(e) => setDeltaInput(e.target.value)}
                        min={-10000}
                        max={10000}
                        placeholder="如 +50 或 -20"
                        className="w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm dark:border-slate-700 dark:bg-slate-800"
                      />
                    </div>
                  )}

                  {modal.kind === 'disable' && (
                    <div className="flex items-start gap-2 rounded-lg border border-rose-200 bg-rose-50 p-3 text-xs text-rose-700 dark:border-rose-900/50 dark:bg-rose-950/30 dark:text-rose-300">
                      <ShieldAlert className="mt-0.5 h-4 w-4 shrink-0" />
                      停用会保留账号数据并立即禁止登录与下线；与封禁相互独立。
                    </div>
                  )}

                  <div>
                    <label className="mb-1.5 block text-xs font-medium text-slate-600 dark:text-slate-300">
                      操作原因（必填 1–255 字符）
                    </label>
                    <textarea
                      rows={3}
                      value={reasonInput}
                      onChange={(e) => setReasonInput(e.target.value)}
                      maxLength={255}
                      placeholder="请填写治理原因，将记录于审计日志…"
                      className="w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm outline-none focus:border-brand-500 dark:border-slate-700 dark:bg-slate-800"
                    />
                  </div>

                  {formError && (
                    <p className="text-xs text-rose-600 dark:text-rose-400">
                      {formError}
                    </p>
                  )}

                  <div className="flex justify-end gap-2">
                    <button
                      type="button"
                      onClick={() => setModal(null)}
                      disabled={modalSubmitting}
                      className="rounded-lg border border-slate-300 px-4 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50 dark:border-slate-600 dark:text-slate-200"
                    >
                      取消
                    </button>
                    <button
                      type="submit"
                      disabled={modalSubmitting}
                      className={cn(
                        'rounded-lg px-4 py-2 text-sm font-medium text-white disabled:opacity-50',
                        modal.kind === 'ban' || modal.kind === 'disable'
                          ? 'bg-rose-600 hover:bg-rose-700'
                          : 'bg-brand-600 hover:bg-brand-700',
                      )}
                    >
                      {modalSubmitting ? '提交中…' : '确认提交'}
                    </button>
                  </div>
                </form>
              )}
            </div>
          </div>,
          document.body,
        )}

      <ConfirmDialog
        open={Boolean(quickConfirm)}
        title={
          quickConfirm?.kind === 'unban'
            ? `确认解封 ${quickConfirm.user.nickname}`
            : quickConfirm?.kind === 'unmute'
              ? `确认解除 ${quickConfirm.user.nickname} 禁言`
              : quickConfirm
                ? `确认重新启用 ${quickConfirm.user.nickname}`
                : ''
        }
        description={
          quickConfirm?.kind === 'unban'
            ? '解封后该用户账号将恢复为正常状态。'
            : quickConfirm?.kind === 'unmute'
              ? '解除禁言后该用户可恢复发帖、提问与评论。'
              : '启用后该账号可重新登录社区。'
        }
        confirmText="确认执行"
        loading={quickMutation.isPending}
        onConfirm={() => quickConfirm && quickMutation.mutate(quickConfirm)}
        onCancel={() => setQuickConfirm(null)}
      />

      <UserSecurityDrawer
        open={Boolean(securityUser)}
        userId={securityUser?.id ?? null}
        username={securityUser?.username}
        nickname={securityUser?.nickname}
        onClose={() => setSecurityUser(null)}
      />

      <UserBadgeModal
        open={Boolean(badgeUser)}
        initialUser={
          badgeUser
            ? {
                id: badgeUser.id,
                username: badgeUser.username,
                nickname: badgeUser.nickname,
              }
            : null
        }
        onClose={() => setBadgeUser(null)}
      />
    </div>
  );
}
