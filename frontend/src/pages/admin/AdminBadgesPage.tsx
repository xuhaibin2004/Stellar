import { useEffect, useState } from 'react';
import { createPortal } from 'react-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Award,
  Edit3,
  Lock,
  Plus,
  Trash2,
  UserPlus,
  X,
} from 'lucide-react';
import {
  createAdminBadge,
  deleteAdminBadge,
  listAdminBadges,
  updateAdminBadge,
} from '@/api/adminOps';
import { UserBadgeModal } from '@/components/admin/UserBadgeModal';
import { ConfirmDialog } from '@/components/common/ConfirmDialog';
import { EmptyState } from '@/components/common/EmptyState';
import { ErrorState, ListSkeleton } from '@/components/common/LoadingSkeleton';
import type { BadgeAdminItem } from '@/types/adminOps';
import { cn } from '@/utils/cn';
import { toast } from 'sonner';

const BADGE_CODE_REGEX = /^[A-Z][A-Z0-9_]{1,31}$/;

type BadgeModalState =
  | { kind: 'create' }
  | { kind: 'edit'; badge: BadgeAdminItem }
  | null;

/** 徽章定义 CRUD 与人工颁撤入口：/admin/badges（仅 ADMIN）。 */
export function AdminBadgesPage() {
  const queryClient = useQueryClient();

  const [formModal, setFormModal] = useState<BadgeModalState>(null);
  const [deleteTarget, setDeleteTarget] = useState<BadgeAdminItem | null>(
    null,
  );
  const [grantModalOpen, setGrantModalOpen] = useState(false);

  const [codeInput, setCodeInput] = useState('');
  const [nameInput, setNameInput] = useState('');
  const [descInput, setDescInput] = useState('');
  const [iconInput, setIconInput] = useState('');
  const [sortOrderInput, setSortOrderInput] = useState('0');
  const [activeInput, setActiveInput] = useState(true);
  const [formError, setFormError] = useState('');

  useEffect(() => {
    if (!formModal) return;
    if (formModal.kind === 'create') {
      setCodeInput('');
      setNameInput('');
      setDescInput('');
      setIconInput('🏅');
      setSortOrderInput('0');
      setActiveInput(true);
    } else {
      setCodeInput(formModal.badge.code);
      setNameInput(formModal.badge.name);
      setDescInput(formModal.badge.description);
      setIconInput(formModal.badge.icon);
      setSortOrderInput(String(formModal.badge.sortOrder));
      setActiveInput(formModal.badge.isActive);
    }
    setFormError('');
  }, [formModal]);

  const badgesQuery = useQuery({
    queryKey: ['admin-badges'],
    queryFn: listAdminBadges,
  });

  const invalidate = () => {
    void queryClient.invalidateQueries({ queryKey: ['admin-badges'] });
    void queryClient.invalidateQueries({ queryKey: ['badges'] });
  };

  const createMutation = useMutation({
    mutationFn: createAdminBadge,
    onSuccess: () => {
      toast.success('自定义徽章已创建');
      setFormModal(null);
      invalidate();
    },
    onError: (err: Error) => setFormError(err.message || '创建徽章失败'),
  });

  const updateMutation = useMutation({
    mutationFn: ({
      id,
      payload,
    }: {
      id: string;
      payload: {
        name: string;
        description: string;
        icon: string;
        sortOrder: number;
        isActive: boolean;
      };
    }) => updateAdminBadge(id, payload),
    onSuccess: () => {
      toast.success('徽章信息已更新');
      setFormModal(null);
      invalidate();
    },
    onError: (err: Error) => setFormError(err.message || '更新徽章失败'),
  });

  const deleteMutation = useMutation({
    mutationFn: (id: string) => deleteAdminBadge(id),
    onSuccess: () => {
      toast.success('徽章已删除');
      setDeleteTarget(null);
      invalidate();
    },
    onError: (err: Error) => toast.error(err.message || '删除徽章失败'),
  });

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    if (!formModal) return;

    const name = nameInput.trim();
    if (!name || name.length > 32) {
      setFormError('徽章名称须为 1–32 个字符');
      return;
    }

    const description = descInput.trim();
    if (!description || description.length > 200) {
      setFormError('徽章说明须为 1–200 个字符');
      return;
    }

    const icon = iconInput.trim();
    if (!icon || icon.length > 16) {
      setFormError('徽章图标（emoji）须为 1–16 个字符');
      return;
    }

    const rawSort = sortOrderInput.trim();
    const sortOrder = rawSort === '' ? 0 : Number(rawSort);
    if (!Number.isInteger(sortOrder) || sortOrder < 0) {
      setFormError('展示序号须为不小于 0 的整数');
      return;
    }

    if (formModal.kind === 'create') {
      const code = codeInput.trim();
      if (!BADGE_CODE_REGEX.test(code)) {
        setFormError(
          '徽章编码须以大写字母开头，仅含大写字母、数字、下划线，长度 2–32 位',
        );
        return;
      }
      setFormError('');
      createMutation.mutate({
        code,
        name,
        description,
        icon,
        sortOrder,
        isActive: activeInput,
      });
      return;
    }

    if (formModal.badge.isSystem && !activeInput) {
      setFormError('系统内置徽章不可停用');
      return;
    }

    setFormError('');
    updateMutation.mutate({
      id: formModal.badge.id,
      payload: {
        name,
        description,
        icon,
        sortOrder,
        isActive: formModal.badge.isSystem ? true : activeInput,
      },
    });
  };

  const badges = badgesQuery.data ?? [];
  const systemCount = badges.filter((b) => b.isSystem).length;
  const saving = createMutation.isPending || updateMutation.isPending;

  return (
    <div className="space-y-5">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="flex items-center gap-2 text-xl font-semibold text-slate-900 dark:text-slate-100">
            <Award className="h-5 w-5 text-brand-600 dark:text-brand-400" />
            徽章与人工颁撤管理
          </h1>
          <p className="mt-1 text-xs text-slate-500 dark:text-slate-400">
            共 {badges.length} 枚徽章（其中系统内置 {systemCount} 枚：不可删除、不可停用、不可修改编码；已有持有者的自定义徽章仅支持停用）。
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          <button
            type="button"
            onClick={() => setGrantModalOpen(true)}
            className="inline-flex items-center gap-1.5 rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm font-medium text-slate-700 transition hover:bg-slate-50 dark:border-slate-700 dark:bg-slate-900 dark:text-slate-200 dark:hover:bg-slate-800"
          >
            <UserPlus className="h-4 w-4 text-amber-600" />
            手动授予 / 撤销徽章
          </button>
          <button
            type="button"
            onClick={() => setFormModal({ kind: 'create' })}
            className="inline-flex items-center gap-1.5 rounded-lg bg-brand-600 px-3.5 py-2 text-sm font-medium text-white transition hover:bg-brand-700"
          >
            <Plus className="h-4 w-4" />
            新建徽章
          </button>
        </div>
      </div>

      {badgesQuery.isLoading ? (
        <ListSkeleton rows={6} />
      ) : badgesQuery.isError ? (
        <ErrorState
          message="加载徽章定义失败"
          onRetry={() => void badgesQuery.refetch()}
        />
      ) : badges.length === 0 ? (
        <EmptyState
          title="暂无徽章定义"
          description="点击右上角创建第一枚社区徽章。"
        />
      ) : (
        <div className="overflow-hidden rounded-xl border border-slate-200 bg-white dark:border-slate-800 dark:bg-slate-900">
          <div className="overflow-x-auto">
            <table className="w-full text-left text-sm">
              <thead className="border-b border-slate-200 bg-slate-50/70 text-xs text-slate-500 dark:border-slate-800 dark:bg-slate-800/40 dark:text-slate-400">
                <tr>
                  <th className="px-4 py-3 font-medium">排序</th>
                  <th className="px-4 py-3 font-medium">徽章</th>
                  <th className="px-4 py-3 font-medium">唯一编码</th>
                  <th className="px-4 py-3 font-medium">获得说明</th>
                  <th className="px-4 py-3 font-medium">类型 / 状态</th>
                  <th className="px-4 py-3 font-medium">持有人数</th>
                  <th className="px-4 py-3 text-right font-medium">操作</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100 dark:divide-slate-800">
                {badges.map((badge) => {
                  const canDelete = !badge.isSystem && badge.holderCount === 0;
                  const deleteDisabledReason = badge.isSystem
                    ? '系统内置徽章禁止删除'
                    : badge.holderCount > 0
                      ? '已有用户获得该徽章，请改用编辑停用'
                      : '';
                  return (
                    <tr
                      key={badge.id}
                      className={cn(
                        'transition hover:bg-slate-50/60 dark:hover:bg-slate-800/30',
                        !badge.isActive && 'opacity-70',
                      )}
                    >
                      <td className="px-4 py-3 font-mono text-xs text-slate-500">
                        {badge.sortOrder}
                      </td>
                      <td className="px-4 py-3">
                        <div className="flex items-center gap-2.5">
                          <span
                            className="flex h-9 w-9 shrink-0 items-center justify-center rounded-lg bg-amber-50 text-lg dark:bg-amber-950/50"
                            aria-hidden="true"
                          >
                            {badge.icon}
                          </span>
                          <span className="font-medium text-slate-900 dark:text-slate-100">
                            {badge.name}
                          </span>
                        </div>
                      </td>
                      <td className="px-4 py-3 font-mono text-xs text-slate-700 dark:text-slate-200">
                        {badge.code}
                      </td>
                      <td className="max-w-xs px-4 py-3 text-xs text-slate-600 dark:text-slate-300">
                        {badge.description}
                      </td>
                      <td className="px-4 py-3">
                        <div className="flex flex-wrap items-center gap-1.5">
                          {badge.isSystem ? (
                            <span className="inline-flex items-center gap-1 rounded-full bg-violet-50 px-2 py-0.5 text-[11px] font-medium text-violet-700 dark:bg-violet-950/60 dark:text-violet-300">
                              <Lock className="h-3 w-3" />
                              系统内置
                            </span>
                          ) : (
                            <span className="inline-flex rounded-full bg-sky-50 px-2 py-0.5 text-[11px] font-medium text-sky-700 dark:bg-sky-950/60 dark:text-sky-300">
                              自定义
                            </span>
                          )}
                          <span
                            className={cn(
                              'inline-flex rounded-full px-2 py-0.5 text-[11px] font-medium',
                              badge.isActive
                                ? 'bg-emerald-50 text-emerald-700 dark:bg-emerald-950/60 dark:text-emerald-300'
                                : 'bg-slate-200 text-slate-600 dark:bg-slate-800 dark:text-slate-400',
                            )}
                          >
                            {badge.isActive ? '启用中' : '已停用'}
                          </span>
                        </div>
                      </td>
                      <td className="px-4 py-3 text-xs font-medium text-slate-700 dark:text-slate-200">
                        {badge.holderCount}
                      </td>
                      <td className="px-4 py-3">
                        <div className="flex justify-end gap-1.5">
                          <button
                            type="button"
                            onClick={() => setFormModal({ kind: 'edit', badge })}
                            className="inline-flex items-center gap-1 rounded-lg border border-slate-200 px-2.5 py-1 text-xs font-medium text-slate-700 hover:bg-slate-50 dark:border-slate-700 dark:text-slate-200 dark:hover:bg-slate-800"
                          >
                            <Edit3 className="h-3 w-3" />
                            编辑
                          </button>
                          <button
                            type="button"
                            disabled={!canDelete}
                            title={deleteDisabledReason || '删除未持有自定义徽章'}
                            aria-label={`删除徽章 ${badge.code}`}
                            onClick={() => setDeleteTarget(badge)}
                            className="inline-flex items-center gap-1 rounded-lg border border-rose-200 px-2.5 py-1 text-xs font-medium text-rose-600 hover:bg-rose-50 disabled:cursor-not-allowed disabled:opacity-40 dark:border-rose-900/50 dark:text-rose-400"
                          >
                            <Trash2 className="h-3 w-3" />
                            删除
                          </button>
                        </div>
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
        </div>
      )}

      {/* 新建 / 编辑徽章弹窗 */}
      {formModal &&
        createPortal(
          <div
            className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/50 p-4 backdrop-blur-xs"
            role="dialog"
            aria-modal="true"
            aria-label={
              formModal.kind === 'create' ? '新建自定义徽章' : '编辑徽章'
            }
            onClick={() => !saving && setFormModal(null)}
          >
            <div
              className="w-full max-w-md rounded-xl border border-slate-200 bg-white p-6 shadow-xl dark:border-slate-700 dark:bg-slate-900"
              onClick={(e) => e.stopPropagation()}
            >
              <div className="flex items-start justify-between gap-3">
                <div>
                  <h2 className="text-base font-semibold text-slate-900 dark:text-slate-100">
                    {formModal.kind === 'create' ? '新建自定义徽章' : '编辑徽章'}
                  </h2>
                  <p className="mt-0.5 text-xs text-slate-500">
                    {formModal.kind === 'create'
                      ? 'code 创建后永久占用不可更改。'
                      : `编码 ${formModal.badge.code}（创建后只读）`}
                  </p>
                </div>
                <button
                  type="button"
                  onClick={() => setFormModal(null)}
                  disabled={saving}
                  aria-label="关闭徽章编辑弹窗"
                  className="rounded-lg p-1 text-slate-400 hover:bg-slate-100 dark:hover:bg-slate-800"
                >
                  <X className="h-4 w-4" />
                </button>
              </div>

              <form onSubmit={handleSubmit} className="mt-4 space-y-4">
                <div>
                  <label
                    htmlFor="badge-code-input"
                    className="mb-1.5 block text-xs font-medium text-slate-600 dark:text-slate-300"
                  >
                    唯一编码（code）
                  </label>
                  <input
                    id="badge-code-input"
                    type="text"
                    value={codeInput}
                    onChange={(e) => setCodeInput(e.target.value.toUpperCase())}
                    disabled={formModal.kind === 'edit'}
                    readOnly={formModal.kind === 'edit'}
                    maxLength={32}
                    placeholder="如 EVENT_WINNER_2026（大写字母开头，2–32 位）"
                    className="w-full rounded-lg border border-slate-300 bg-white px-3 py-2 font-mono text-sm outline-none focus:border-brand-500 disabled:cursor-not-allowed disabled:bg-slate-100 disabled:text-slate-500 dark:border-slate-700 dark:bg-slate-800 dark:disabled:bg-slate-800/60"
                  />
                </div>

                <div className="grid grid-cols-3 gap-3">
                  <div className="col-span-2">
                    <label
                      htmlFor="badge-name-input"
                      className="mb-1.5 block text-xs font-medium text-slate-600 dark:text-slate-300"
                    >
                      展示名称（1–32 字）
                    </label>
                    <input
                      id="badge-name-input"
                      type="text"
                      value={nameInput}
                      onChange={(e) => setNameInput(e.target.value)}
                      maxLength={32}
                      placeholder="如 社区先锋"
                      className="w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm outline-none focus:border-brand-500 dark:border-slate-700 dark:bg-slate-800"
                    />
                  </div>
                  <div>
                    <label
                      htmlFor="badge-icon-input"
                      className="mb-1.5 block text-xs font-medium text-slate-600 dark:text-slate-300"
                    >
                      图标 Emoji
                    </label>
                    <input
                      id="badge-icon-input"
                      type="text"
                      value={iconInput}
                      onChange={(e) => setIconInput(e.target.value)}
                      maxLength={16}
                      className="w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-center text-base outline-none focus:border-brand-500 dark:border-slate-700 dark:bg-slate-800"
                    />
                  </div>
                </div>

                <div>
                  <label
                    htmlFor="badge-desc-input"
                    className="mb-1.5 block text-xs font-medium text-slate-600 dark:text-slate-300"
                  >
                    获得条件说明（1–200 字）
                  </label>
                  <textarea
                    id="badge-desc-input"
                    rows={3}
                    value={descInput}
                    onChange={(e) => setDescInput(e.target.value)}
                    maxLength={200}
                    placeholder="展示在徽章图鉴卡片的获得说明…"
                    className="w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm outline-none focus:border-brand-500 dark:border-slate-700 dark:bg-slate-800"
                  />
                </div>

                <div className="grid grid-cols-2 items-end gap-3">
                  <div>
                    <label
                      htmlFor="badge-sort-input"
                      className="mb-1.5 block text-xs font-medium text-slate-600 dark:text-slate-300"
                    >
                      展示序号（&gt;= 0）
                    </label>
                    <input
                      id="badge-sort-input"
                      type="number"
                      min={0}
                      value={sortOrderInput}
                      onChange={(e) => setSortOrderInput(e.target.value)}
                      className="w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm outline-none focus:border-brand-500 dark:border-slate-700 dark:bg-slate-800"
                    />
                  </div>

                  <label className="flex items-center gap-2 rounded-lg border border-slate-200 px-3 py-2 text-xs text-slate-700 dark:border-slate-800 dark:text-slate-300">
                    <input
                      id="badge-active-checkbox"
                      type="checkbox"
                      checked={activeInput}
                      disabled={
                        formModal.kind === 'edit' && formModal.badge.isSystem
                      }
                      onChange={(e) => setActiveInput(e.target.checked)}
                      className="h-4 w-4 rounded border-slate-300 text-brand-600 disabled:cursor-not-allowed"
                    />
                    <span>
                      启用中
                      {formModal.kind === 'edit' &&
                        formModal.badge.isSystem &&
                        '（内置锁定）'}
                    </span>
                  </label>
                </div>

                {formError && (
                  <p className="text-xs text-rose-600 dark:text-rose-400">
                    {formError}
                  </p>
                )}

                <div className="flex justify-end gap-2">
                  <button
                    type="button"
                    onClick={() => setFormModal(null)}
                    disabled={saving}
                    className="rounded-lg border border-slate-300 px-4 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50 dark:border-slate-600 dark:text-slate-200"
                  >
                    取消
                  </button>
                  <button
                    type="submit"
                    disabled={saving}
                    className="rounded-lg bg-brand-600 px-4 py-2 text-sm font-medium text-white hover:bg-brand-700 disabled:opacity-50"
                  >
                    {saving ? '保存中…' : '保存'}
                  </button>
                </div>
              </form>
            </div>
          </div>,
          document.body,
        )}

      <ConfirmDialog
        open={Boolean(deleteTarget)}
        danger
        title={
          deleteTarget
            ? `确认删除徽章「${deleteTarget.name}（${deleteTarget.code}）」`
            : ''
        }
        description="仅未持有自定义徽章允许删除；删除后原 code 仍永久占用不可复用。"
        confirmText="确认删除"
        loading={deleteMutation.isPending}
        onConfirm={() =>
          deleteTarget && deleteMutation.mutate(deleteTarget.id)
        }
        onCancel={() => setDeleteTarget(null)}
      />

      <UserBadgeModal
        open={grantModalOpen}
        onClose={() => setGrantModalOpen(false)}
      />
    </div>
  );
}
