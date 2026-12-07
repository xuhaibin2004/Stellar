import { useEffect, useState } from 'react';
import { createPortal } from 'react-dom';
import { Link } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  CheckCircle2,
  Edit3,
  ExternalLink,
  FolderKanban,
  PauseCircle,
  Plus,
  X,
} from 'lucide-react';
import {
  activateAdminBoard,
  createAdminBoard,
  deactivateAdminBoard,
  listAdminBoards,
  updateAdminBoard,
} from '@/api/adminOps';
import { ConfirmDialog } from '@/components/common/ConfirmDialog';
import { EmptyState } from '@/components/common/EmptyState';
import { ErrorState, ListSkeleton } from '@/components/common/LoadingSkeleton';
import type { Board } from '@/types/adminOps';
import { cn } from '@/utils/cn';
import { toast } from 'sonner';

const BOARD_SLUG_REGEX = /^[a-z0-9][a-z0-9-]{1,30}$/;

type BoardModalState =
  | { kind: 'create' }
  | { kind: 'edit'; board: Board }
  | null;

type BoardStatusConfirm =
  | { kind: 'activate' | 'deactivate'; board: Board }
  | null;

/** 板块管理页：/admin/boards（仅 ADMIN）。 */
export function AdminBoardsPage() {
  const queryClient = useQueryClient();
  const [modal, setModal] = useState<BoardModalState>(null);
  const [statusConfirm, setStatusConfirm] = useState<BoardStatusConfirm>(null);

  const [slugInput, setSlugInput] = useState('');
  const [nameInput, setNameInput] = useState('');
  const [descriptionInput, setDescriptionInput] = useState('');
  const [sortOrderInput, setSortOrderInput] = useState('100');
  const [formError, setFormError] = useState('');

  useEffect(() => {
    if (!modal) return;
    if (modal.kind === 'create') {
      setSlugInput('');
      setNameInput('');
      setDescriptionInput('');
      setSortOrderInput('100');
    } else {
      setSlugInput(modal.board.slug);
      setNameInput(modal.board.name);
      setDescriptionInput(modal.board.description ?? '');
      setSortOrderInput(String(modal.board.sortOrder));
    }
    setFormError('');
  }, [modal]);

  const boardsQuery = useQuery({
    queryKey: ['admin-boards'],
    queryFn: listAdminBoards,
  });

  const invalidate = () => {
    void queryClient.invalidateQueries({ queryKey: ['admin-boards'] });
    void queryClient.invalidateQueries({ queryKey: ['boards'] });
  };

  const createMutation = useMutation({
    mutationFn: createAdminBoard,
    onSuccess: () => {
      toast.success('板块已创建');
      setModal(null);
      invalidate();
    },
    onError: (err: Error) => setFormError(err.message || '创建板块失败'),
  });

  const updateMutation = useMutation({
    mutationFn: ({
      id,
      payload,
    }: {
      id: string;
      payload: { name: string; description: string; sortOrder: number };
    }) => updateAdminBoard(id, payload),
    onSuccess: () => {
      toast.success('板块配置已保存');
      setModal(null);
      invalidate();
    },
    onError: (err: Error) => setFormError(err.message || '更新板块失败'),
  });

  const toggleMutation = useMutation({
    mutationFn: ({
      kind,
      id,
    }: {
      kind: 'activate' | 'deactivate';
      id: string;
    }) =>
      kind === 'activate'
        ? activateAdminBoard(id)
        : deactivateAdminBoard(id),
    onSuccess: (_, vars) => {
      toast.success(vars.kind === 'activate' ? '板块已启用' : '板块已停用');
      setStatusConfirm(null);
      invalidate();
    },
    onError: (err: Error) => toast.error(err.message || '状态更新失败'),
  });

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    if (!modal) return;

    const name = nameInput.trim();
    if (name.length < 2 || name.length > 20) {
      setFormError('板块名称须为 2–20 个字符');
      return;
    }

    const description = descriptionInput.trim();
    if (description.length > 255) {
      setFormError('板块简介不能超过 255 个字符');
      return;
    }

    const rawSort = sortOrderInput.trim();
    const sortOrder = rawSort === '' ? 100 : Number(rawSort);
    if (!Number.isInteger(sortOrder) || sortOrder < 0 || sortOrder > 999) {
      setFormError('排序值须为 0–999 之间的整数');
      return;
    }

    if (modal.kind === 'create') {
      const slug = slugInput.trim();
      if (!BOARD_SLUG_REGEX.test(slug)) {
        setFormError(
          'slug 须以小写字母或数字开头，仅含小写字母、数字、连字符，长度 2–31 位',
        );
        return;
      }
      setFormError('');
      createMutation.mutate({
        slug,
        name,
        description: description || null,
        sortOrder,
      });
      return;
    }

    setFormError('');
    updateMutation.mutate({
      id: modal.board.id,
      payload: {
        name,
        description,
        sortOrder,
      },
    });
  };

  const saving = createMutation.isPending || updateMutation.isPending;
  const boards = boardsQuery.data ?? [];
  const activeCount = boards.filter((b) => b.active).length;

  return (
    <div className="space-y-5">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="flex items-center gap-2 text-xl font-semibold text-slate-900 dark:text-slate-100">
            <FolderKanban className="h-5 w-5 text-brand-600 dark:text-brand-400" />
            板块管理
          </h1>
          <p className="mt-1 text-xs text-slate-500 dark:text-slate-400">
            管理全站内容板块展示排序与启停（共 {boards.length} 个板块，其中{' '}
            {activeCount} 个启用中；slug 创建后不可修改以保证 URL 稳定）。
          </p>
        </div>

        <button
          type="button"
          onClick={() => setModal({ kind: 'create' })}
          className="inline-flex items-center gap-1.5 rounded-lg bg-brand-600 px-3.5 py-2 text-sm font-medium text-white transition hover:bg-brand-700"
        >
          <Plus className="h-4 w-4" />
          新建板块
        </button>
      </div>

      {boardsQuery.isLoading ? (
        <ListSkeleton rows={5} />
      ) : boardsQuery.isError ? (
        <ErrorState
          message="加载板块列表失败"
          onRetry={() => void boardsQuery.refetch()}
        />
      ) : boards.length === 0 ? (
        <EmptyState title="暂无板块配置" description="点击右上角创建第一个板块。" />
      ) : (
        <div className="overflow-hidden rounded-xl border border-slate-200 bg-white dark:border-slate-800 dark:bg-slate-900">
          <div className="overflow-x-auto">
            <table className="w-full text-left text-sm">
              <thead className="border-b border-slate-200 bg-slate-50/70 text-xs text-slate-500 dark:border-slate-800 dark:bg-slate-800/40 dark:text-slate-400">
                <tr>
                  <th className="px-4 py-3 font-medium">排序</th>
                  <th className="px-4 py-3 font-medium">标识（slug）</th>
                  <th className="px-4 py-3 font-medium">板块名称与简介</th>
                  <th className="px-4 py-3 font-medium">帖子数</th>
                  <th className="px-4 py-3 font-medium">问题数</th>
                  <th className="px-4 py-3 font-medium">状态</th>
                  <th className="px-4 py-3 text-right font-medium">操作</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100 dark:divide-slate-800">
                {boards.map((board) => (
                  <tr
                    key={board.id}
                    className={cn(
                      'transition hover:bg-slate-50/60 dark:hover:bg-slate-800/30',
                      !board.active && 'opacity-70',
                    )}
                  >
                    <td className="px-4 py-3 font-mono text-xs text-slate-600 dark:text-slate-300">
                      {board.sortOrder}
                    </td>
                    <td className="px-4 py-3 font-mono text-xs text-slate-700 dark:text-slate-200">
                      {board.slug}
                    </td>
                    <td className="px-4 py-3">
                      <div className="flex items-center gap-1.5 font-medium text-slate-900 dark:text-slate-100">
                        <span>{board.name}</span>
                        {board.active && (
                          <Link
                            to={`/boards/${board.slug}`}
                            aria-label={`访问 ${board.name} 前台板块`}
                            className="text-slate-400 hover:text-brand-600 dark:hover:text-brand-400"
                          >
                            <ExternalLink className="h-3.5 w-3.5" />
                          </Link>
                        )}
                      </div>
                      <p className="mt-0.5 line-clamp-2 max-w-md text-xs text-slate-500 dark:text-slate-400">
                        {board.description || '—'}
                      </p>
                    </td>
                    <td className="px-4 py-3 text-xs text-slate-600 dark:text-slate-300">
                      {board.postCount}
                    </td>
                    <td className="px-4 py-3 text-xs text-slate-600 dark:text-slate-300">
                      {board.questionCount}
                    </td>
                    <td className="px-4 py-3">
                      <span
                        className={cn(
                          'inline-flex rounded-full px-2 py-0.5 text-[11px] font-medium',
                          board.active
                            ? 'bg-emerald-50 text-emerald-700 dark:bg-emerald-950/60 dark:text-emerald-300'
                            : 'bg-slate-100 text-slate-600 dark:bg-slate-800 dark:text-slate-400',
                        )}
                      >
                        {board.active ? '启用中' : '已停用'}
                      </span>
                    </td>
                    <td className="px-4 py-3">
                      <div className="flex justify-end gap-1.5">
                        <button
                          type="button"
                          onClick={() => setModal({ kind: 'edit', board })}
                          className="inline-flex items-center gap-1 rounded-lg border border-slate-200 px-2.5 py-1 text-xs font-medium text-slate-700 hover:bg-slate-50 dark:border-slate-700 dark:text-slate-200 dark:hover:bg-slate-800"
                        >
                          <Edit3 className="h-3 w-3" />
                          编辑
                        </button>
                        {board.active ? (
                          <button
                            type="button"
                            onClick={() =>
                              setStatusConfirm({ kind: 'deactivate', board })
                            }
                            className="inline-flex items-center gap-1 rounded-lg border border-amber-200 px-2.5 py-1 text-xs font-medium text-amber-700 hover:bg-amber-50 dark:border-amber-900/50 dark:text-amber-300 dark:hover:bg-amber-950/40"
                          >
                            <PauseCircle className="h-3 w-3" />
                            停用
                          </button>
                        ) : (
                          <button
                            type="button"
                            onClick={() =>
                              setStatusConfirm({ kind: 'activate', board })
                            }
                            className="inline-flex items-center gap-1 rounded-lg border border-emerald-200 px-2.5 py-1 text-xs font-medium text-emerald-700 hover:bg-emerald-50 dark:border-emerald-900/50 dark:text-emerald-300 dark:hover:bg-emerald-950/40"
                          >
                            <CheckCircle2 className="h-3 w-3" />
                            启用
                          </button>
                        )}
                      </div>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </div>
      )}

      {/* 新建 / 编辑板块弹窗 */}
      {modal &&
        createPortal(
          <div
            className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/50 p-4 backdrop-blur-xs"
            role="dialog"
            aria-modal="true"
            aria-label={modal.kind === 'create' ? '新建板块' : '编辑板块'}
            onClick={() => !saving && setModal(null)}
          >
            <div
              className="w-full max-w-md rounded-xl border border-slate-200 bg-white p-6 shadow-xl dark:border-slate-700 dark:bg-slate-900"
              onClick={(e) => e.stopPropagation()}
            >
              <div className="flex items-start justify-between gap-3">
                <div>
                  <h2 className="text-base font-semibold text-slate-900 dark:text-slate-100">
                    {modal.kind === 'create' ? '新建板块' : '编辑板块'}
                  </h2>
                  <p className="mt-0.5 text-xs text-slate-500">
                    {modal.kind === 'create'
                      ? 'slug 创建后不可修改，请谨慎填写 URL 标识。'
                      : `正在编辑板块：${modal.board.name}`}
                  </p>
                </div>
                <button
                  type="button"
                  onClick={() => setModal(null)}
                  disabled={saving}
                  aria-label="关闭弹窗"
                  className="rounded-lg p-1 text-slate-400 hover:bg-slate-100 dark:hover:bg-slate-800"
                >
                  <X className="h-4 w-4" />
                </button>
              </div>

              <form onSubmit={handleSubmit} className="mt-4 space-y-4">
                <div>
                  <label
                    htmlFor="board-slug-input"
                    className="mb-1.5 block text-xs font-medium text-slate-600 dark:text-slate-300"
                  >
                    URL 标识（slug）
                  </label>
                  <input
                    id="board-slug-input"
                    type="text"
                    value={slugInput}
                    onChange={(e) => setSlugInput(e.target.value)}
                    disabled={modal.kind === 'edit'}
                    readOnly={modal.kind === 'edit'}
                    placeholder="如 backend、frontend-qa（2–31 位小写字母/数字/连字符）"
                    className="w-full rounded-lg border border-slate-300 bg-white px-3 py-2 font-mono text-sm outline-none focus:border-brand-500 disabled:cursor-not-allowed disabled:bg-slate-100 disabled:text-slate-500 dark:border-slate-700 dark:bg-slate-800 dark:disabled:bg-slate-800/60"
                  />
                  {modal.kind === 'edit' && (
                    <p className="mt-1 text-[11px] text-slate-400">
                      slug 创建后永久锁定，编辑保存时不会提交变更。
                    </p>
                  )}
                </div>

                <div>
                  <label
                    htmlFor="board-name-input"
                    className="mb-1.5 block text-xs font-medium text-slate-600 dark:text-slate-300"
                  >
                    展示名称（2–20 字符）
                  </label>
                  <input
                    id="board-name-input"
                    type="text"
                    value={nameInput}
                    onChange={(e) => setNameInput(e.target.value)}
                    maxLength={20}
                    placeholder="请输入板块名称"
                    className="w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm outline-none focus:border-brand-500 dark:border-slate-700 dark:bg-slate-800"
                  />
                </div>

                <div>
                  <label
                    htmlFor="board-sort-input"
                    className="mb-1.5 block text-xs font-medium text-slate-600 dark:text-slate-300"
                  >
                    排序值（0–999，越小越靠前）
                  </label>
                  <input
                    id="board-sort-input"
                    type="number"
                    min={0}
                    max={999}
                    value={sortOrderInput}
                    onChange={(e) => setSortOrderInput(e.target.value)}
                    className="w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm outline-none focus:border-brand-500 dark:border-slate-700 dark:bg-slate-800"
                  />
                </div>

                <div>
                  <label
                    htmlFor="board-desc-input"
                    className="mb-1.5 block text-xs font-medium text-slate-600 dark:text-slate-300"
                  >
                    板块简介（选填，最多 255 字符）
                  </label>
                  <textarea
                    id="board-desc-input"
                    rows={3}
                    value={descriptionInput}
                    onChange={(e) => setDescriptionInput(e.target.value)}
                    maxLength={255}
                    placeholder="简要说明板块主题与发帖规范…"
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

      {/* 启用/停用确认弹窗 */}
      <ConfirmDialog
        open={Boolean(statusConfirm)}
        danger={statusConfirm?.kind === 'deactivate'}
        title={
          statusConfirm?.kind === 'deactivate'
            ? `确认停用板块「${statusConfirm.board.name}」`
            : statusConfirm
              ? `确认启用板块「${statusConfirm.board.name}」`
              : ''
        }
        description={
          statusConfirm?.kind === 'deactivate'
            ? '停用后用户无法在该板块发布新帖/新问题，前台导航将隐藏该板块，既有内容仍可正常浏览。'
            : '启用后该板块将在前台导航与发帖/提问下拉选项中重新显示。'
        }
        confirmText={statusConfirm?.kind === 'deactivate' ? '确认停用' : '确认启用'}
        loading={toggleMutation.isPending}
        onConfirm={() =>
          statusConfirm &&
          toggleMutation.mutate({
            kind: statusConfirm.kind,
            id: statusConfirm.board.id,
          })
        }
        onCancel={() => setStatusConfirm(null)}
      />
    </div>
  );
}
