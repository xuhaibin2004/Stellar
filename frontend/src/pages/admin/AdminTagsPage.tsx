import { useEffect, useState } from 'react';
import { createPortal } from 'react-dom';
import { Link } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  CheckCircle2,
  Edit3,
  GitMerge,
  PauseCircle,
  Plus,
  Search,
  Tag as TagIcon,
  Tags,
  Trash2,
  X,
} from 'lucide-react';
import {
  activateAdminTag,
  addAdminTagAlias,
  createAdminTag,
  deactivateAdminTag,
  deleteAdminTag,
  listAdminTagAliases,
  listAdminTags,
  mergeAdminTags,
  removeAdminTagAlias,
  updateAdminTag,
} from '@/api/adminOps';
import { ContentModerationModal } from '@/components/admin/ContentModerationModal';
import { ConfirmDialog } from '@/components/common/ConfirmDialog';
import { EmptyState } from '@/components/common/EmptyState';
import { ErrorState, ListSkeleton } from '@/components/common/LoadingSkeleton';
import { Pagination } from '@/components/content/Pagination';
import type { AdminTagItem, TagAliasItem } from '@/types/adminOps';
import { formatDateTime } from '@/utils/format';
import { cn } from '@/utils/cn';
import { toast } from 'sonner';

type TagActiveFilter = 'ALL' | 'ACTIVE' | 'INACTIVE';

type TagModalState =
  | { kind: 'create' }
  | { kind: 'edit'; tag: AdminTagItem }
  | null;

/** 标签治理、别名与合并页：/admin/tags（仅 ADMIN）。 */
export function AdminTagsPage() {
  const queryClient = useQueryClient();

  const [keywordInput, setKeywordInput] = useState('');
  const [keyword, setKeyword] = useState('');
  const [activeFilter, setActiveFilter] = useState<TagActiveFilter>('ALL');
  const [page, setPage] = useState(1);

  const [formModal, setFormModal] = useState<TagModalState>(null);
  const [deactivateTarget, setDeactivateTarget] = useState<AdminTagItem | null>(
    null,
  );
  const [deleteTarget, setDeleteTarget] = useState<AdminTagItem | null>(null);
  const [aliasDrawerTag, setAliasDrawerTag] = useState<AdminTagItem | null>(
    null,
  );
  const [mergeOpen, setMergeOpen] = useState(false);

  // 新建 / 编辑弹窗状态
  const [nameInput, setNameInput] = useState('');
  const [descInput, setDescInput] = useState('');
  const [aliasesInput, setAliasesInput] = useState('');
  const [keepOldNameAsAlias, setKeepOldNameAsAlias] = useState(false);
  const [formError, setFormError] = useState('');

  // 别名抽屉状态
  const [newAliasInput, setNewAliasInput] = useState('');
  const [aliasError, setAliasError] = useState('');
  const [aliasDeleteTarget, setAliasDeleteTarget] =
    useState<TagAliasItem | null>(null);

  // 合并弹窗状态
  const [mergeSourceKeyword, setMergeSourceKeyword] = useState('');
  const [mergeTargetKeyword, setMergeTargetKeyword] = useState('');
  const [mergeSourceId, setMergeSourceId] = useState('');
  const [mergeTargetId, setMergeTargetId] = useState('');
  const [mergeError, setMergeError] = useState('');
  const [mergeConfirmOpen, setMergeConfirmOpen] = useState(false);

  useEffect(() => {
    if (!formModal) return;
    if (formModal.kind === 'create') {
      setNameInput('');
      setDescInput('');
      setAliasesInput('');
      setKeepOldNameAsAlias(false);
    } else {
      setNameInput(formModal.tag.name);
      setDescInput(formModal.tag.description ?? '');
      setAliasesInput('');
      setKeepOldNameAsAlias(false);
    }
    setFormError('');
  }, [formModal]);

  useEffect(() => {
    if (!aliasDrawerTag) {
      setNewAliasInput('');
      setAliasError('');
      setAliasDeleteTarget(null);
    }
  }, [aliasDrawerTag]);

  const tagsQuery = useQuery({
    queryKey: ['admin-tags', keyword, activeFilter, page],
    queryFn: () =>
      listAdminTags({
        keyword: keyword || undefined,
        active:
          activeFilter === 'ALL'
            ? undefined
            : activeFilter === 'ACTIVE',
        page,
        pageSize: 10,
      }),
  });

  const aliasesQuery = useQuery({
    queryKey: ['admin-tag-aliases', aliasDrawerTag?.id],
    queryFn: () => listAdminTagAliases(aliasDrawerTag!.id),
    enabled: Boolean(aliasDrawerTag),
  });

  const mergeSourcesQuery = useQuery({
    queryKey: ['admin-tags-merge-source', mergeSourceKeyword],
    queryFn: () =>
      listAdminTags({
        keyword: mergeSourceKeyword || undefined,
        page: 1,
        pageSize: 50,
      }),
    enabled: mergeOpen,
  });

  const mergeTargetsQuery = useQuery({
    queryKey: ['admin-tags-merge-target', mergeTargetKeyword],
    queryFn: () =>
      listAdminTags({
        keyword: mergeTargetKeyword || undefined,
        active: true,
        page: 1,
        pageSize: 50,
      }),
    enabled: mergeOpen,
  });

  const invalidate = () => {
    void queryClient.invalidateQueries({ queryKey: ['admin-tags'] });
    void queryClient.invalidateQueries({ queryKey: ['admin-tag-aliases'] });
    void queryClient.invalidateQueries({ queryKey: ['tags-hot'] });
    void queryClient.invalidateQueries({ queryKey: ['tags'] });
  };

  const createMutation = useMutation({
    mutationFn: createAdminTag,
    onSuccess: () => {
      toast.success('标签已创建');
      setFormModal(null);
      invalidate();
    },
    onError: (err: Error) => setFormError(err.message || '创建标签失败'),
  });

  const updateMutation = useMutation({
    mutationFn: ({
      id,
      payload,
    }: {
      id: string;
      payload: {
        name: string;
        description?: string | null;
        keepOldNameAsAlias?: boolean;
      };
    }) => updateAdminTag(id, payload),
    onSuccess: () => {
      toast.success('标签更新成功');
      setFormModal(null);
      invalidate();
    },
    onError: (err: Error) => setFormError(err.message || '更新标签失败'),
  });

  const activateMutation = useMutation({
    mutationFn: (id: string) => activateAdminTag(id),
    onSuccess: () => {
      toast.success('标签已启用');
      invalidate();
    },
    onError: (err: Error) => toast.error(err.message || '启用失败'),
  });

  const deactivateMutation = useMutation({
    mutationFn: ({ id, reason }: { id: string; reason: string }) =>
      deactivateAdminTag(id, reason),
    onSuccess: () => {
      toast.success('标签已停用');
      setDeactivateTarget(null);
      invalidate();
    },
    onError: (err: Error) => toast.error(err.message || '停用失败'),
  });

  const deleteMutation = useMutation({
    mutationFn: (id: string) => deleteAdminTag(id),
    onSuccess: () => {
      toast.success('空标签已删除');
      setDeleteTarget(null);
      invalidate();
    },
    onError: (err: Error) => toast.error(err.message || '删除失败'),
  });

  const addAliasMutation = useMutation({
    mutationFn: ({ tagId, alias }: { tagId: string; alias: string }) =>
      addAdminTagAlias(tagId, alias),
    onSuccess: () => {
      toast.success('别名已添加');
      setNewAliasInput('');
      setAliasError('');
      invalidate();
    },
    onError: (err: Error) => setAliasError(err.message || '添加别名失败'),
  });

  const removeAliasMutation = useMutation({
    mutationFn: ({ tagId, aliasId }: { tagId: string; aliasId: string }) =>
      removeAdminTagAlias(tagId, aliasId),
    onSuccess: () => {
      toast.success('别名已删除');
      setAliasDeleteTarget(null);
      invalidate();
    },
    onError: (err: Error) => toast.error(err.message || '删除别名失败'),
  });

  const mergeMutation = useMutation({
    mutationFn: mergeAdminTags,
    onSuccess: (merged) => {
      toast.success(`合并完成，内容已并入「${merged.name}」`);
      setMergeConfirmOpen(false);
      setMergeOpen(false);
      setMergeSourceId('');
      setMergeTargetId('');
      invalidate();
    },
    onError: (err: Error) => {
      setMergeConfirmOpen(false);
      setMergeError(err.message || '标签合并失败');
    },
  });

  const handleSearch = (e: React.FormEvent) => {
    e.preventDefault();
    setPage(1);
    setKeyword(keywordInput.trim());
  };

  const handleFormSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    if (!formModal) return;

    const name = nameInput.trim();
    if (!name || name.length > 20) {
      setFormError('标签名须为 1–20 个字符');
      return;
    }

    const description = descInput.trim();
    if (description.length > 200) {
      setFormError('标签简介不能超过 200 个字符');
      return;
    }

    if (formModal.kind === 'create') {
      const parsedAliases = aliasesInput
        .split(/[\n,，]+/)
        .map((s) => s.trim())
        .filter(Boolean);
      const uniqueAliases = Array.from(new Set(parsedAliases));
      if (uniqueAliases.length > 10) {
        setFormError('初始别名最多填写 10 个');
        return;
      }
      if (uniqueAliases.some((a) => a.length > 20)) {
        setFormError('单个别名不能超过 20 个字符');
        return;
      }
      setFormError('');
      createMutation.mutate({
        name,
        description: description || null,
        aliases: uniqueAliases.length > 0 ? uniqueAliases : undefined,
      });
      return;
    }

    setFormError('');
    updateMutation.mutate({
      id: formModal.tag.id,
      payload: {
        name,
        description,
        keepOldNameAsAlias,
      },
    });
  };

  const openMergeModal = (sourceTag?: AdminTagItem) => {
    setMergeSourceId(sourceTag?.id ?? '');
    setMergeTargetId('');
    setMergeSourceKeyword('');
    setMergeTargetKeyword('');
    setMergeError('');
    setMergeOpen(true);
  };

  const handleMergePrecheck = (e: React.FormEvent) => {
    e.preventDefault();
    if (!mergeSourceId || !mergeTargetId) {
      setMergeError('请选择源标签与目标标签');
      return;
    }
    if (mergeSourceId === mergeTargetId) {
      setMergeError('源标签与目标标签不能相同，不能把标签合并到它自己');
      return;
    }
    setMergeError('');
    setMergeConfirmOpen(true);
  };

  const items = tagsQuery.data?.list ?? [];
  const formSaving = createMutation.isPending || updateMutation.isPending;
  const drawerAliases = aliasesQuery.data ?? aliasDrawerTag?.aliases ?? [];

  const sourceList = mergeSourcesQuery.data?.list ?? [];
  const targetList = (mergeTargetsQuery.data?.list ?? []).filter(
    (item) => item.active,
  );
  const selectedSourceName =
    sourceList.find((item) => item.id === mergeSourceId)?.name ??
    items.find((item) => item.id === mergeSourceId)?.name ??
    mergeSourceId;
  const selectedTargetName =
    targetList.find((item) => item.id === mergeTargetId)?.name ??
    mergeTargetId;

  return (
    <div className="space-y-5">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="flex items-center gap-2 text-xl font-semibold text-slate-900 dark:text-slate-100">
            <Tags className="h-5 w-5 text-brand-600 dark:text-brand-400" />
            标签与别名治理
          </h1>
          <p className="mt-1 text-xs text-slate-500 dark:text-slate-400">
            维护社区标签、同义别名映射、停用下线与规范合并（合并不可逆，目标必须为启用态）。
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          <button
            type="button"
            onClick={() => openMergeModal()}
            className="inline-flex items-center gap-1.5 rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm font-medium text-slate-700 transition hover:bg-slate-50 dark:border-slate-700 dark:bg-slate-900 dark:text-slate-200 dark:hover:bg-slate-800"
          >
            <GitMerge className="h-4 w-4 text-amber-600" />
            合并标签
          </button>
          <button
            type="button"
            onClick={() => setFormModal({ kind: 'create' })}
            className="inline-flex items-center gap-1.5 rounded-lg bg-brand-600 px-3.5 py-2 text-sm font-medium text-white transition hover:bg-brand-700"
          >
            <Plus className="h-4 w-4" />
            新建标签
          </button>
        </div>
      </div>

      {/* 筛选栏 */}
      <form
        onSubmit={handleSearch}
        className="flex flex-wrap items-center gap-3 rounded-xl border border-slate-200 bg-white p-3.5 dark:border-slate-800 dark:bg-slate-900"
      >
        <div className="relative min-w-[220px] flex-1">
          <Search className="pointer-events-none absolute top-1/2 left-3 h-4 w-4 -translate-y-1/2 text-slate-400" />
          <input
            type="search"
            value={keywordInput}
            onChange={(e) => setKeywordInput(e.target.value)}
            maxLength={50}
            placeholder="搜索标签名称或别名…"
            className="w-full rounded-lg border border-slate-200 bg-white py-2 pr-3 pl-9 text-sm outline-none focus:border-brand-500 dark:border-slate-700 dark:bg-slate-800"
          />
        </div>

        <select
          aria-label="筛选标签启用状态"
          value={activeFilter}
          onChange={(e) => {
            setActiveFilter(e.target.value as TagActiveFilter);
            setPage(1);
          }}
          className="rounded-lg border border-slate-200 bg-white px-3 py-2 text-sm dark:border-slate-700 dark:bg-slate-800"
        >
          <option value="ALL">全部状态</option>
          <option value="ACTIVE">仅已启用</option>
          <option value="INACTIVE">仅已停用</option>
        </select>

        <button
          type="submit"
          className="rounded-lg bg-slate-900 px-4 py-2 text-sm font-medium text-white hover:bg-slate-800 dark:bg-slate-100 dark:text-slate-900"
        >
          筛选
        </button>
      </form>

      {tagsQuery.isLoading ? (
        <ListSkeleton rows={6} />
      ) : tagsQuery.isError ? (
        <ErrorState
          message="加载标签列表失败"
          onRetry={() => void tagsQuery.refetch()}
        />
      ) : items.length === 0 ? (
        <EmptyState
          title="没有匹配的标签"
          description="尝试调整关键词或启用状态筛选。"
        />
      ) : (
        <div className="overflow-hidden rounded-xl border border-slate-200 bg-white dark:border-slate-800 dark:bg-slate-900">
          <ul className="divide-y divide-slate-100 dark:divide-slate-800">
            {items.map((tag) => {
              const isEmptyTag = tag.postCount === 0 && tag.questionCount === 0;
              return (
                <li
                  key={tag.id}
                  className={cn(
                    'flex flex-col gap-3 p-4 sm:flex-row sm:items-center sm:justify-between',
                    !tag.active && 'bg-slate-50/60 dark:bg-slate-900/40',
                  )}
                >
                  <div className="min-w-0 flex-1 space-y-1.5">
                    <div className="flex flex-wrap items-center gap-2">
                      <Link
                        to={`/tags/${tag.id}`}
                        className="inline-flex items-center gap-1 font-semibold text-slate-900 hover:text-brand-600 dark:text-slate-100 dark:hover:text-brand-400"
                      >
                        <TagIcon className="h-3.5 w-3.5 text-brand-500" />
                        {tag.name}
                      </Link>
                      <span className="font-mono text-xs text-slate-400">
                        #{tag.id}
                      </span>
                      <span
                        className={cn(
                          'rounded-full px-2 py-0.5 text-[11px] font-medium',
                          tag.active
                            ? 'bg-emerald-50 text-emerald-700 dark:bg-emerald-950/60 dark:text-emerald-300'
                            : 'bg-slate-200 text-slate-600 dark:bg-slate-800 dark:text-slate-400',
                        )}
                      >
                        {tag.active ? '启用中' : '已停用'}
                      </span>
                      <span className="text-xs text-slate-500 dark:text-slate-400">
                        帖子 {tag.postCount} · 问题 {tag.questionCount}
                      </span>
                      <span className="text-xs text-slate-400">
                        更新于 {formatDateTime(tag.updatedAt)}
                      </span>
                    </div>

                    {tag.description && (
                      <p className="text-xs text-slate-600 dark:text-slate-300">
                        {tag.description}
                      </p>
                    )}

                    {/* 别名列表芯片 */}
                    <div className="flex flex-wrap items-center gap-1.5">
                      <span className="text-[11px] text-slate-400">别名：</span>
                      {tag.aliases.length === 0 ? (
                        <span className="text-[11px] text-slate-400">暂无</span>
                      ) : (
                        tag.aliases.map((alias) => (
                          <span
                            key={alias.id}
                            title={
                              alias.source === 'MERGE'
                                ? `合并自标签 #${alias.mergedFromTagId ?? '未知'}`
                                : '管理员手动添加'
                            }
                            className={cn(
                              'inline-flex items-center gap-1 rounded-md px-2 py-0.5 text-[11px]',
                              alias.source === 'MERGE'
                                ? 'bg-violet-50 text-violet-700 dark:bg-violet-950/50 dark:text-violet-300'
                                : 'bg-sky-50 text-sky-700 dark:bg-sky-950/50 dark:text-sky-300',
                            )}
                          >
                            <span>{alias.alias}</span>
                            <span className="opacity-70">
                              [{alias.source === 'MERGE' ? 'MERGE' : 'MANUAL'}]
                            </span>
                          </span>
                        ))
                      )}
                    </div>
                  </div>

                  <div className="flex flex-wrap items-center gap-1.5">
                    <button
                      type="button"
                      onClick={() => setFormModal({ kind: 'edit', tag })}
                      className="inline-flex items-center gap-1 rounded-lg border border-slate-200 px-2.5 py-1 text-xs font-medium text-slate-700 hover:bg-slate-50 dark:border-slate-700 dark:text-slate-200 dark:hover:bg-slate-800"
                    >
                      <Edit3 className="h-3 w-3" />
                      编辑
                    </button>

                    <button
                      type="button"
                      onClick={() => setAliasDrawerTag(tag)}
                      className="inline-flex items-center gap-1 rounded-lg border border-slate-200 px-2.5 py-1 text-xs font-medium text-slate-700 hover:bg-slate-50 dark:border-slate-700 dark:text-slate-200 dark:hover:bg-slate-800"
                    >
                      管理别名 ({tag.aliases.length})
                    </button>

                    {tag.active ? (
                      <button
                        type="button"
                        onClick={() => setDeactivateTarget(tag)}
                        className="inline-flex items-center gap-1 rounded-lg border border-amber-200 px-2.5 py-1 text-xs font-medium text-amber-700 hover:bg-amber-50 dark:border-amber-900/50 dark:text-amber-300"
                      >
                        <PauseCircle className="h-3 w-3" />
                        停用
                      </button>
                    ) : (
                      <button
                        type="button"
                        disabled={activateMutation.isPending}
                        onClick={() => activateMutation.mutate(tag.id)}
                        className="inline-flex items-center gap-1 rounded-lg border border-emerald-200 px-2.5 py-1 text-xs font-medium text-emerald-700 hover:bg-emerald-50 disabled:opacity-50 dark:border-emerald-900/50 dark:text-emerald-300"
                      >
                        <CheckCircle2 className="h-3 w-3" />
                        启用
                      </button>
                    )}

                    <button
                      type="button"
                      onClick={() => openMergeModal(tag)}
                      className="inline-flex items-center gap-1 rounded-lg border border-slate-200 px-2.5 py-1 text-xs font-medium text-slate-700 hover:bg-slate-50 dark:border-slate-700 dark:text-slate-200 dark:hover:bg-slate-800"
                    >
                      <GitMerge className="h-3 w-3" />
                      合并
                    </button>

                    <button
                      type="button"
                      disabled={!isEmptyTag}
                      title={
                        isEmptyTag
                          ? '删除无关联内容的空标签'
                          : '仅无关联内容的空标签可删除，请改用合并或停用'
                      }
                      onClick={() => setDeleteTarget(tag)}
                      className="inline-flex items-center gap-1 rounded-lg border border-rose-200 px-2.5 py-1 text-xs font-medium text-rose-600 hover:bg-rose-50 disabled:cursor-not-allowed disabled:opacity-40 dark:border-rose-900/50 dark:text-rose-400"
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

      {tagsQuery.data && (
        <Pagination
          page={tagsQuery.data.page}
          pageSize={tagsQuery.data.pageSize}
          total={tagsQuery.data.total}
          onChange={setPage}
        />
      )}

      {/* 新建 / 编辑标签弹窗 */}
      {formModal &&
        createPortal(
          <div
            className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/50 p-4 backdrop-blur-xs"
            role="dialog"
            aria-modal="true"
            aria-label={formModal.kind === 'create' ? '新建标签' : '编辑标签'}
            onClick={() => !formSaving && setFormModal(null)}
          >
            <div
              className="w-full max-w-md rounded-xl border border-slate-200 bg-white p-6 shadow-xl dark:border-slate-700 dark:bg-slate-900"
              onClick={(e) => e.stopPropagation()}
            >
              <div className="flex items-start justify-between gap-3">
                <div>
                  <h2 className="text-base font-semibold text-slate-900 dark:text-slate-100">
                    {formModal.kind === 'create' ? '新建标签' : '编辑标签'}
                  </h2>
                  <p className="mt-0.5 text-xs text-slate-500">
                    名称与别名共用全局唯一命名空间（大小写不敏感）。
                  </p>
                </div>
                <button
                  type="button"
                  onClick={() => setFormModal(null)}
                  disabled={formSaving}
                  aria-label="关闭弹窗"
                  className="rounded-lg p-1 text-slate-400 hover:bg-slate-100 dark:hover:bg-slate-800"
                >
                  <X className="h-4 w-4" />
                </button>
              </div>

              <form onSubmit={handleFormSubmit} className="mt-4 space-y-4">
                <div>
                  <label
                    htmlFor="tag-name-input"
                    className="mb-1.5 block text-xs font-medium text-slate-600 dark:text-slate-300"
                  >
                    标签名称（1–20 字符）
                  </label>
                  <input
                    id="tag-name-input"
                    type="text"
                    value={nameInput}
                    onChange={(e) => setNameInput(e.target.value)}
                    maxLength={20}
                    placeholder="如 TypeScript"
                    className="w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm outline-none focus:border-brand-500 dark:border-slate-700 dark:bg-slate-800"
                  />
                </div>

                <div>
                  <label
                    htmlFor="tag-desc-input"
                    className="mb-1.5 block text-xs font-medium text-slate-600 dark:text-slate-300"
                  >
                    标签简介（选填，最多 200 字符）
                  </label>
                  <textarea
                    id="tag-desc-input"
                    rows={3}
                    value={descInput}
                    onChange={(e) => setDescInput(e.target.value)}
                    maxLength={200}
                    placeholder="补充说明该技术标签适用范围…"
                    className="w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm outline-none focus:border-brand-500 dark:border-slate-700 dark:bg-slate-800"
                  />
                </div>

                {formModal.kind === 'create' ? (
                  <div>
                    <label
                      htmlFor="tag-aliases-input"
                      className="mb-1.5 block text-xs font-medium text-slate-600 dark:text-slate-300"
                    >
                      初始别名（选填，逗号或换行分隔，最多 10 个）
                    </label>
                    <textarea
                      id="tag-aliases-input"
                      rows={2}
                      value={aliasesInput}
                      onChange={(e) => setAliasesInput(e.target.value)}
                      placeholder="例如 ts, typescript-lang"
                      className="w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm outline-none focus:border-brand-500 dark:border-slate-700 dark:bg-slate-800"
                    />
                  </div>
                ) : (
                  <label className="flex items-start gap-2 rounded-lg border border-slate-200 bg-slate-50 px-3 py-2.5 text-xs text-slate-700 dark:border-slate-800 dark:bg-slate-800/40 dark:text-slate-300">
                    <input
                      type="checkbox"
                      checked={keepOldNameAsAlias}
                      onChange={(e) => setKeepOldNameAsAlias(e.target.checked)}
                      className="mt-0.5 h-4 w-4 rounded border-slate-300 text-brand-600"
                    />
                    <span>
                      将旧名称保留为别名（keepOldNameAsAlias）
                      <span className="mt-0.5 block text-[11px] text-slate-400">
                        改名后仍允许发帖时自动把旧名称映射为新标签（仅大小写不敏感变更时生效）。
                      </span>
                    </span>
                  </label>
                )}

                {formError && (
                  <p className="text-xs text-rose-600 dark:text-rose-400">
                    {formError}
                  </p>
                )}

                <div className="flex justify-end gap-2">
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
                    {formSaving ? '保存中…' : '保存'}
                  </button>
                </div>
              </form>
            </div>
          </div>,
          document.body,
        )}

      {/* 停用原因弹窗 */}
      <ContentModerationModal
        open={Boolean(deactivateTarget)}
        title={
          deactivateTarget
            ? `停用标签「${deactivateTarget.name}」`
            : '停用标签'
        }
        description="停用后前台不再推荐该标签、新发内容不可选用；既有内容与旧链接仍可访问。"
        confirmText="确认停用"
        required={false}
        loading={deactivateMutation.isPending}
        onConfirm={(reason) =>
          deactivateTarget &&
          deactivateMutation.mutate({ id: deactivateTarget.id, reason })
        }
        onCancel={() => setDeactivateTarget(null)}
      />

      {/* 删除空标签二次确认 */}
      <ConfirmDialog
        open={Boolean(deleteTarget)}
        danger
        title={
          deleteTarget ? `确认删除空标签「${deleteTarget.name}」` : ''
        }
        description="删除操作将一并移除该标签及其别名与关注记录，物理删除后不可恢复。"
        confirmText="确认删除"
        loading={deleteMutation.isPending}
        onConfirm={() =>
          deleteTarget && deleteMutation.mutate(deleteTarget.id)
        }
        onCancel={() => setDeleteTarget(null)}
      />

      {/* 别名管理右侧抽屉 */}
      {aliasDrawerTag &&
        createPortal(
          <div
            className="fixed inset-0 z-50 flex justify-end bg-slate-900/40 backdrop-blur-xs"
            role="dialog"
            aria-modal="true"
            aria-label="管理标签别名"
            onClick={() => setAliasDrawerTag(null)}
          >
            <div
              className="flex h-full w-full max-w-md flex-col bg-white shadow-2xl dark:bg-slate-900"
              onClick={(e) => e.stopPropagation()}
            >
              <div className="flex items-center justify-between border-b border-slate-200 px-5 py-4 dark:border-slate-800">
                <div>
                  <h2 className="text-base font-semibold text-slate-900 dark:text-slate-100">
                    管理标签别名
                  </h2>
                  <p className="mt-0.5 text-xs text-slate-500">
                    主标签：{aliasDrawerTag.name}（#{aliasDrawerTag.id}）
                  </p>
                </div>
                <button
                  type="button"
                  onClick={() => setAliasDrawerTag(null)}
                  aria-label="关闭别名抽屉"
                  className="rounded-lg p-1 text-slate-400 hover:bg-slate-100 dark:hover:bg-slate-800"
                >
                  <X className="h-4 w-4" />
                </button>
              </div>

              <div className="min-h-0 flex-1 space-y-4 overflow-y-auto p-5">
                <form
                  onSubmit={(e) => {
                    e.preventDefault();
                    const alias = newAliasInput.trim();
                    if (!alias || alias.length > 20) {
                      setAliasError('别名须为 1–20 个字符');
                      return;
                    }
                    setAliasError('');
                    addAliasMutation.mutate({
                      tagId: aliasDrawerTag.id,
                      alias,
                    });
                  }}
                  className="space-y-2"
                >
                  <label
                    htmlFor="tag-alias-new-input"
                    className="block text-xs font-medium text-slate-600 dark:text-slate-300"
                  >
                    新增别名
                  </label>
                  <div className="flex gap-2">
                    <input
                      id="tag-alias-new-input"
                      type="text"
                      value={newAliasInput}
                      onChange={(e) => setNewAliasInput(e.target.value)}
                      maxLength={20}
                      placeholder="输入别名，如 js"
                      className="min-w-0 flex-1 rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm outline-none focus:border-brand-500 dark:border-slate-700 dark:bg-slate-800"
                    />
                    <button
                      type="submit"
                      disabled={addAliasMutation.isPending}
                      className="rounded-lg bg-brand-600 px-3.5 py-2 text-sm font-medium text-white hover:bg-brand-700 disabled:opacity-50"
                    >
                      添加
                    </button>
                  </div>
                  {aliasError && (
                    <p className="text-xs text-rose-600 dark:text-rose-400">
                      {aliasError}
                    </p>
                  )}
                </form>

                {aliasesQuery.isLoading ? (
                  <ListSkeleton rows={3} />
                ) : drawerAliases.length === 0 ? (
                  <EmptyState
                    title="暂无别名"
                    description="上方输入框可直接新增同义词映射。"
                  />
                ) : (
                  <ul className="divide-y divide-slate-100 rounded-xl border border-slate-200 dark:divide-slate-800 dark:border-slate-800">
                    {drawerAliases.map((alias) => (
                      <li
                        key={alias.id}
                        className="flex items-center justify-between gap-2 px-3.5 py-2.5 text-sm"
                      >
                        <div>
                          <div className="flex items-center gap-2">
                            <span className="font-medium text-slate-900 dark:text-slate-100">
                              {alias.alias}
                            </span>
                            <span
                              className={cn(
                                'rounded px-1.5 py-0.5 text-[10px] font-medium',
                                alias.source === 'MERGE'
                                  ? 'bg-violet-50 text-violet-700 dark:bg-violet-950/60 dark:text-violet-300'
                                  : 'bg-sky-50 text-sky-700 dark:bg-sky-950/60 dark:text-sky-300',
                              )}
                            >
                              {alias.source === 'MERGE'
                                ? `合并来源 #${alias.mergedFromTagId ?? '—'}`
                                : '手动添加'}
                            </span>
                          </div>
                          <p className="text-[11px] text-slate-400">
                            创建于 {formatDateTime(alias.createdAt)}
                          </p>
                        </div>

                        <button
                          type="button"
                          onClick={() => setAliasDeleteTarget(alias)}
                          aria-label={`删除别名 ${alias.alias}`}
                          className="rounded-lg p-1.5 text-rose-500 hover:bg-rose-50 dark:hover:bg-rose-950/40"
                        >
                          <Trash2 className="h-4 w-4" />
                        </button>
                      </li>
                    ))}
                  </ul>
                )}
              </div>
            </div>
          </div>,
          document.body,
        )}

      <ConfirmDialog
        open={Boolean(aliasDeleteTarget)}
        danger
        title={
          aliasDeleteTarget
            ? `确认移除别名「${aliasDeleteTarget.alias}」`
            : ''
        }
        description="移除后该名称将不再自动映射到主标签。"
        confirmText="移除"
        loading={removeAliasMutation.isPending}
        onConfirm={() =>
          aliasDrawerTag &&
          aliasDeleteTarget &&
          removeAliasMutation.mutate({
            tagId: aliasDrawerTag.id,
            aliasId: aliasDeleteTarget.id,
          })
        }
        onCancel={() => setAliasDeleteTarget(null)}
      />

      {/* 标签合并弹窗 */}
      {mergeOpen &&
        createPortal(
          <div
            className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/50 p-4 backdrop-blur-xs"
            role="dialog"
            aria-modal="true"
            aria-label="合并标签"
            onClick={() => !mergeMutation.isPending && setMergeOpen(false)}
          >
            <div
              className="w-full max-w-lg rounded-xl border border-slate-200 bg-white p-6 shadow-xl dark:border-slate-700 dark:bg-slate-900"
              onClick={(e) => e.stopPropagation()}
            >
              <div className="flex items-start justify-between gap-3">
                <div>
                  <h2 className="text-base font-semibold text-slate-900 dark:text-slate-100">
                    合并标签
                  </h2>
                  <p className="mt-0.5 text-xs text-slate-500">
                    源标签的全部帖子、问题与关注关系将迁移至目标标签，源标签删除并自动成为目标标签的
                    MERGE 别名。
                  </p>
                </div>
                <button
                  type="button"
                  onClick={() => setMergeOpen(false)}
                  aria-label="关闭合并弹窗"
                  className="rounded-lg p-1 text-slate-400 hover:bg-slate-100 dark:hover:bg-slate-800"
                >
                  <X className="h-4 w-4" />
                </button>
              </div>

              <form onSubmit={handleMergePrecheck} className="mt-4 space-y-4">
                <div>
                  <label
                    htmlFor="merge-source-select"
                    className="mb-1.5 block text-xs font-medium text-slate-600 dark:text-slate-300"
                  >
                    源标签（将被物理删除）
                  </label>
                  <input
                    type="search"
                    value={mergeSourceKeyword}
                    onChange={(e) => setMergeSourceKeyword(e.target.value)}
                    placeholder="按关键词缩小源标签候选…"
                    className="mb-2 w-full rounded-lg border border-slate-200 bg-white px-3 py-1.5 text-xs dark:border-slate-700 dark:bg-slate-800"
                  />
                  <select
                    id="merge-source-select"
                    value={mergeSourceId}
                    onChange={(e) => setMergeSourceId(e.target.value)}
                    className="w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm dark:border-slate-700 dark:bg-slate-800"
                  >
                    <option value="">请选择源标签…</option>
                    {sourceList.map((tag) => (
                      <option key={tag.id} value={tag.id}>
                        {tag.name}（帖子 {tag.postCount} · 问题{' '}
                        {tag.questionCount}
                        {tag.active ? '' : ' · 已停用'}）
                      </option>
                    ))}
                  </select>
                </div>

                <div>
                  <label
                    htmlFor="merge-target-select"
                    className="mb-1.5 block text-xs font-medium text-slate-600 dark:text-slate-300"
                  >
                    目标标签（保留，仅启用态可选）
                  </label>
                  <input
                    type="search"
                    value={mergeTargetKeyword}
                    onChange={(e) => setMergeTargetKeyword(e.target.value)}
                    placeholder="按关键词缩小目标标签候选…"
                    className="mb-2 w-full rounded-lg border border-slate-200 bg-white px-3 py-1.5 text-xs dark:border-slate-700 dark:bg-slate-800"
                  />
                  <select
                    id="merge-target-select"
                    value={mergeTargetId}
                    onChange={(e) => setMergeTargetId(e.target.value)}
                    className="w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm dark:border-slate-700 dark:bg-slate-800"
                  >
                    <option value="">请选择目标标签…</option>
                    {targetList.map((tag) => (
                      <option key={tag.id} value={tag.id}>
                        {tag.name}（帖子 {tag.postCount} · 问题{' '}
                        {tag.questionCount}）
                      </option>
                    ))}
                  </select>
                </div>

                {mergeError && (
                  <p className="text-xs text-rose-600 dark:text-rose-400">
                    {mergeError}
                  </p>
                )}

                <div className="flex justify-end gap-2">
                  <button
                    type="button"
                    onClick={() => setMergeOpen(false)}
                    className="rounded-lg border border-slate-300 px-4 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50 dark:border-slate-600 dark:text-slate-200"
                  >
                    取消
                  </button>
                  <button
                    type="submit"
                    className="rounded-lg bg-amber-600 px-4 py-2 text-sm font-medium text-white hover:bg-amber-700"
                  >
                    下一步确认合并
                  </button>
                </div>
              </form>
            </div>
          </div>,
          document.body,
        )}

      <ConfirmDialog
        open={mergeConfirmOpen}
        danger
        title={`确认将「${selectedSourceName}」合并入「${selectedTargetName}」`}
        description="该操作不可逆：源标签会被永久删除，其名将保留为目标标签的 MERGE 别名。"
        confirmText="确认不可逆合并"
        loading={mergeMutation.isPending}
        onConfirm={() =>
          mergeMutation.mutate({
            sourceTagId: mergeSourceId,
            targetTagId: mergeTargetId,
          })
        }
        onCancel={() => setMergeConfirmOpen(false)}
      />
    </div>
  );
}
