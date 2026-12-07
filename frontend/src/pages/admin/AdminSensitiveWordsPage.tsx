import { useEffect, useState } from 'react';
import { createPortal } from 'react-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  AlertTriangle,
  CheckCircle2,
  Edit3,
  FlaskConical,
  PauseCircle,
  Plus,
  RefreshCw,
  Search,
  ShieldAlert,
  ShieldCheck,
  Trash2,
  Upload,
  X,
} from 'lucide-react';
import {
  activateAdminSensitiveWord,
  batchImportSensitiveWords,
  batchStatusSensitiveWords,
  createAdminSensitiveWord,
  deactivateAdminSensitiveWord,
  deleteAdminSensitiveWord,
  dryRunSensitiveWords,
  getSensitiveWordStatus,
  listAdminSensitiveWords,
  reloadSensitiveWords,
  updateAdminSensitiveWord,
} from '@/api/adminOps';
import { ContentModerationModal } from '@/components/admin/ContentModerationModal';
import { ConfirmDialog } from '@/components/common/ConfirmDialog';
import { EmptyState } from '@/components/common/EmptyState';
import { ErrorState, ListSkeleton } from '@/components/common/LoadingSkeleton';
import { Pagination } from '@/components/content/Pagination';
import type {
  AdminSensitiveWordItem,
  SensitiveWordBatchImportResponse,
  SensitiveWordCategory,
  SensitiveWordDryRunResponse,
  SensitiveWordMatchMode,
} from '@/types/adminOps';
import {
  SENSITIVE_WORD_CATEGORY_META,
  SENSITIVE_WORD_CATEGORY_OPTIONS,
  SENSITIVE_WORD_MATCH_MODE_LABELS,
  SENSITIVE_WORD_SOURCE_LABELS,
} from '@/utils/adminLabels';
import { formatDateTime } from '@/utils/format';
import { cn } from '@/utils/cn';
import { toast } from 'sonner';

type ActiveFilter = 'ALL' | 'ACTIVE' | 'INACTIVE';

type WordModalState =
  | { kind: 'create' }
  | { kind: 'edit'; item: AdminSensitiveWordItem }
  | null;

type BulkActionState = { active: boolean; ids: string[] } | null;

/** 动态敏感词词库、批量导入、试测与热更新管理页：/admin/sensitive-words（仅 ADMIN）。 */
export function AdminSensitiveWordsPage() {
  const queryClient = useQueryClient();

  const [keywordInput, setKeywordInput] = useState('');
  const [keyword, setKeyword] = useState('');
  const [categoryFilter, setCategoryFilter] = useState<
    'ALL' | SensitiveWordCategory
  >('ALL');
  const [matchModeFilter, setMatchModeFilter] = useState<
    'ALL' | SensitiveWordMatchMode
  >('ALL');
  const [activeFilter, setActiveFilter] = useState<ActiveFilter>('ALL');
  const [page, setPage] = useState(1);

  const [selectedIds, setSelectedIds] = useState<string[]>([]);
  const [formModal, setFormModal] = useState<WordModalState>(null);
  const [deactivateTarget, setDeactivateTarget] =
    useState<AdminSensitiveWordItem | null>(null);
  const [deleteTarget, setDeleteTarget] =
    useState<AdminSensitiveWordItem | null>(null);
  const [bulkModal, setBulkModal] = useState<BulkActionState>(null);
  const [importOpen, setImportOpen] = useState(false);
  const [dryRunOpen, setDryRunOpen] = useState(false);

  // 新建 / 编辑词条弹窗状态
  const [wordInput, setWordInput] = useState('');
  const [wordCategory, setWordCategory] =
    useState<SensitiveWordCategory>('OTHER');
  const [wordMatchMode, setWordMatchMode] =
    useState<SensitiveWordMatchMode>('CONTAINS');
  const [wordActive, setWordActive] = useState(true);
  const [wordRemark, setWordRemark] = useState('');
  const [formError, setFormError] = useState('');

  // 批量导入状态
  const [importText, setImportText] = useState('');
  const [importCategory, setImportCategory] =
    useState<SensitiveWordCategory>('OTHER');
  const [importMatchMode, setImportMatchMode] =
    useState<SensitiveWordMatchMode>('CONTAINS');
  const [skipDuplicates, setSkipDuplicates] = useState(true);
  const [importRemark, setImportRemark] = useState('');
  const [importError, setImportError] = useState('');
  const [importResult, setImportResult] =
    useState<SensitiveWordBatchImportResponse | null>(null);

  // 试测状态
  const [dryRunText, setDryRunText] = useState('');
  const [dryRunError, setDryRunError] = useState('');
  const [dryRunResult, setDryRunResult] =
    useState<SensitiveWordDryRunResponse | null>(null);

  useEffect(() => {
    if (!formModal) return;
    if (formModal.kind === 'create') {
      setWordInput('');
      setWordCategory('OTHER');
      setWordMatchMode('CONTAINS');
      setWordActive(true);
      setWordRemark('');
    } else {
      const { item } = formModal;
      setWordInput(item.word);
      setWordCategory(
        (item.category as SensitiveWordCategory) || 'OTHER',
      );
      setWordMatchMode(
        (item.matchMode as SensitiveWordMatchMode) || 'CONTAINS',
      );
      setWordActive(item.active);
      setWordRemark(item.remark ?? '');
    }
    setFormError('');
  }, [formModal]);

  useEffect(() => {
    if (importOpen) {
      setImportError('');
      setImportResult(null);
    }
  }, [importOpen]);

  useEffect(() => {
    if (dryRunOpen) {
      setDryRunError('');
      setDryRunResult(null);
    }
  }, [dryRunOpen]);

  const statusQuery = useQuery({
    queryKey: ['admin-sensitive-word-status'],
    queryFn: getSensitiveWordStatus,
  });

  const listQuery = useQuery({
    queryKey: [
      'admin-sensitive-words',
      keyword,
      categoryFilter,
      matchModeFilter,
      activeFilter,
      page,
    ],
    queryFn: () =>
      listAdminSensitiveWords({
        keyword: keyword || undefined,
        category: categoryFilter,
        matchMode: matchModeFilter,
        active:
          activeFilter === 'ALL'
            ? undefined
            : activeFilter === 'ACTIVE',
        page,
        pageSize: 10,
      }),
  });

  const invalidate = () => {
    void queryClient.invalidateQueries({
      queryKey: ['admin-sensitive-word-status'],
    });
    void queryClient.invalidateQueries({ queryKey: ['admin-sensitive-words'] });
  };

  const reloadMutation = useMutation({
    mutationFn: reloadSensitiveWords,
    onSuccess: (nextStatus) => {
      queryClient.setQueryData(['admin-sensitive-word-status'], nextStatus);
      toast.success(`全站热重载完成（当前版本 v${nextStatus.dbVersion}）`);
    },
    onError: (err: Error) => toast.error(err.message || '热重载失败'),
  });

  const createMutation = useMutation({
    mutationFn: createAdminSensitiveWord,
    onSuccess: () => {
      toast.success('词条已添加并触发词库广播');
      setFormModal(null);
      invalidate();
    },
    onError: (err: Error) => setFormError(err.message || '新增词条失败'),
  });

  const updateMutation = useMutation({
    mutationFn: ({
      id,
      payload,
    }: {
      id: string;
      payload: {
        word: string;
        category: SensitiveWordCategory;
        matchMode: SensitiveWordMatchMode;
        remark: string;
      };
    }) => updateAdminSensitiveWord(id, payload),
    onSuccess: () => {
      toast.success('词条已更新');
      setFormModal(null);
      invalidate();
    },
    onError: (err: Error) => setFormError(err.message || '更新词条失败'),
  });

  const activateMutation = useMutation({
    mutationFn: (id: string) => activateAdminSensitiveWord(id),
    onSuccess: () => {
      toast.success('词条已启用');
      invalidate();
    },
    onError: (err: Error) => toast.error(err.message || '启用失败'),
  });

  const deactivateMutation = useMutation({
    mutationFn: ({ id, reason }: { id: string; reason: string }) =>
      deactivateAdminSensitiveWord(id, reason),
    onSuccess: () => {
      toast.success('词条已停用');
      setDeactivateTarget(null);
      invalidate();
    },
    onError: (err: Error) => toast.error(err.message || '停用失败'),
  });

  const deleteMutation = useMutation({
    mutationFn: (id: string) => deleteAdminSensitiveWord(id),
    onSuccess: () => {
      toast.success('词条已删除并释放唯一键');
      setDeleteTarget(null);
      setSelectedIds([]);
      invalidate();
    },
    onError: (err: Error) => toast.error(err.message || '删除失败'),
  });

  const batchStatusMutation = useMutation({
    mutationFn: batchStatusSensitiveWords,
    onSuccess: (res) => {
      toast.success(
        `批量处理完成：请求 ${res.requested} 条，实际变更 ${res.updated} 条（当前版本 v${res.version}）`,
      );
      setBulkModal(null);
      setSelectedIds([]);
      invalidate();
    },
    onError: (err: Error) => toast.error(err.message || '批量启停失败'),
  });

  const batchImportMutation = useMutation({
    mutationFn: batchImportSensitiveWords,
    onSuccess: (res) => {
      setImportResult(res);
      setImportError('');
      toast.success(
        `批量导入完成：成功 ${res.imported} 条，跳过 ${res.skipped} 条`,
      );
      invalidate();
    },
    onError: (err: Error) => setImportError(err.message || '批量导入失败'),
  });

  const dryRunMutation = useMutation({
    mutationFn: dryRunSensitiveWords,
    onSuccess: (res) => {
      setDryRunResult(res);
      setDryRunError('');
    },
    onError: (err: Error) => setDryRunError(err.message || '试测请求失败'),
  });

  const items = listQuery.data?.list ?? [];
  const selectedSet = new Set(selectedIds);
  const allCurrentSelected =
    items.length > 0 && items.every((item) => selectedSet.has(item.id));

  const toggleSelectAll = () => {
    if (allCurrentSelected) {
      setSelectedIds([]);
    } else {
      setSelectedIds(items.map((item) => item.id).slice(0, 200));
    }
  };

  const toggleRow = (id: string) => {
    setSelectedIds((prev) => {
      if (prev.includes(id)) return prev.filter((item) => item !== id);
      if (prev.length >= 200) {
        toast.warning('单次批量启停最多选择 200 条');
        return prev;
      }
      return [...prev, id];
    });
  };

  const handleSearch = (e: React.FormEvent) => {
    e.preventDefault();
    setPage(1);
    setKeyword(keywordInput.trim());
  };

  const handleFormSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    if (!formModal) return;

    const word = wordInput.trim();
    if (!word || word.length > 64) {
      setFormError('词条原文须为 1–64 个字符');
      return;
    }
    const remark = wordRemark.trim();
    if (remark.length > 200) {
      setFormError('备注不能超过 200 个字符');
      return;
    }

    setFormError('');
    if (formModal.kind === 'create') {
      createMutation.mutate({
        word,
        category: wordCategory,
        matchMode: wordMatchMode,
        active: wordActive,
        remark: remark || null,
      });
    } else {
      updateMutation.mutate({
        id: formModal.item.id,
        payload: {
          word,
          category: wordCategory,
          matchMode: wordMatchMode,
          // 显式传字符串（含空串）以支持清空备注
          remark,
        },
      });
    }
  };

  const parsedImportWords = importText
    .split('\n')
    .map((line) => line.trim())
    .filter(Boolean);

  const handleImportSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    if (parsedImportWords.length === 0) {
      setImportError('请至少输入一条待导入词条');
      return;
    }
    if (parsedImportWords.length > 500) {
      setImportError('单次批量导入上限为 500 条，请分批提交');
      return;
    }
    const oversized = parsedImportWords.find((w) => w.length > 64);
    if (oversized) {
      setImportError(`存在超过 64 字符的词条：「${oversized.slice(0, 20)}…」`);
      return;
    }
    if (importRemark.trim().length > 200) {
      setImportError('统一备注不能超过 200 个字符');
      return;
    }
    setImportError('');
    batchImportMutation.mutate({
      words: parsedImportWords,
      category: importCategory,
      matchMode: importMatchMode,
      skipDuplicates,
      remark: importRemark.trim() || null,
    });
  };

  const handleDryRunSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    if (!dryRunText.trim()) {
      setDryRunError('请输入待测文本');
      return;
    }
    if (dryRunText.length > 5000) {
      setDryRunError('待测文本最多 5000 个字符');
      return;
    }
    setDryRunError('');
    dryRunMutation.mutate(dryRunText);
  };

  const statusData = statusQuery.data;
  const versionSynced =
    statusData &&
    String(statusData.dbVersion) === String(statusData.localMatcherVersion);
  const formSaving = createMutation.isPending || updateMutation.isPending;

  return (
    <div className="space-y-5">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="flex items-center gap-2 text-xl font-semibold text-slate-900 dark:text-slate-100">
            <ShieldAlert className="h-5 w-5 text-brand-600 dark:text-brand-400" />
            动态敏感词词库
          </h1>
          <p className="mt-1 text-xs text-slate-500 dark:text-slate-400">
            管理全站拦截规则（NFKC 归一化 + 静态基线融合），支持批量导入、试测诊断与 Redis 广播热更新。
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          <button
            type="button"
            onClick={() => setDryRunOpen(true)}
            className="inline-flex items-center gap-1.5 rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50 dark:border-slate-700 dark:bg-slate-900 dark:text-slate-200 dark:hover:bg-slate-800"
          >
            <FlaskConical className="h-4 w-4 text-sky-600" />
            词库试测
          </button>
          <button
            type="button"
            onClick={() => setImportOpen(true)}
            className="inline-flex items-center gap-1.5 rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50 dark:border-slate-700 dark:bg-slate-900 dark:text-slate-200 dark:hover:bg-slate-800"
          >
            <Upload className="h-4 w-4 text-amber-600" />
            批量导入
          </button>
          <button
            type="button"
            onClick={() => setFormModal({ kind: 'create' })}
            className="inline-flex items-center gap-1.5 rounded-lg bg-brand-600 px-3.5 py-2 text-sm font-medium text-white hover:bg-brand-700"
          >
            <Plus className="h-4 w-4" />
            新增词条
          </button>
        </div>
      </div>

      {/* 顶部词库状态巡检条 */}
      {statusData && (
        <div
          className={cn(
            'rounded-xl border p-4',
            versionSynced
              ? 'border-slate-200 bg-white dark:border-slate-800 dark:bg-slate-900'
              : 'border-amber-300 bg-amber-50/70 dark:border-amber-800 dark:bg-amber-950/30',
          )}
        >
          <div className="flex flex-wrap items-center justify-between gap-3">
            <div className="flex flex-wrap items-center gap-2.5 text-xs">
              <span
                className={cn(
                  'inline-flex items-center gap-1 rounded-full px-2.5 py-1 font-semibold',
                  versionSynced
                    ? 'bg-emerald-50 text-emerald-700 dark:bg-emerald-950/60 dark:text-emerald-300'
                    : 'bg-amber-100 text-amber-800 dark:bg-amber-900/70 dark:text-amber-200',
                )}
              >
                {versionSynced ? (
                  <>
                    <ShieldCheck className="h-3.5 w-3.5" />
                    内核版本已收敛
                  </>
                ) : (
                  <>
                    <AlertTriangle className="h-3.5 w-3.5" />
                    版本未收敛（等待广播或 30s 对账）
                  </>
                )}
              </span>

              <span className="font-mono text-slate-700 dark:text-slate-200">
                DB 版本：v{statusData.dbVersion} / 本机内核：v
                {statusData.localMatcherVersion}
              </span>

              <span
                className={cn(
                  'rounded-full px-2 py-0.5 font-medium',
                  statusData.redisSyncEnabled
                    ? 'bg-sky-50 text-sky-700 dark:bg-sky-950/60 dark:text-sky-300'
                    : 'bg-slate-100 text-slate-600 dark:bg-slate-800 dark:text-slate-400',
                )}
              >
                {statusData.redisSyncEnabled
                  ? 'Redis 同步广播已开启'
                  : 'Redis 未启用（周期对账）'}
              </span>
            </div>

            <button
              type="button"
              disabled={reloadMutation.isPending}
              onClick={() => reloadMutation.mutate()}
              className="inline-flex items-center gap-1.5 rounded-lg border border-slate-300 bg-white px-3 py-1.5 text-xs font-medium text-slate-700 hover:bg-slate-50 disabled:opacity-50 dark:border-slate-700 dark:bg-slate-800 dark:text-slate-200"
            >
              <RefreshCw
                className={cn(
                  'h-3.5 w-3.5',
                  reloadMutation.isPending && 'animate-spin',
                )}
              />
              {reloadMutation.isPending ? '重载中…' : '强制全站热重载'}
            </button>
          </div>

          <div className="mt-3 flex flex-wrap items-center gap-x-5 gap-y-1 text-xs text-slate-500 dark:text-slate-400">
            <span>动态启用：{statusData.activeCount} 条</span>
            <span>动态停用：{statusData.inactiveCount} 条</span>
            <span>静态基线：{statusData.staticBaselineCount} 条</span>
            <span className="font-medium text-slate-700 dark:text-slate-200">
              当前生效总词数：{statusData.effectiveCount} 条
            </span>
            <span>
              最近变更：
              {statusData.lastUpdatedAt
                ? formatDateTime(statusData.lastUpdatedAt)
                : '—'}
            </span>
          </div>
        </div>
      )}

      {/* 筛选条 */}
      <form
        onSubmit={handleSearch}
        className="flex flex-wrap items-center gap-3 rounded-xl border border-slate-200 bg-white p-3.5 dark:border-slate-800 dark:bg-slate-900"
      >
        <div className="relative min-w-[200px] flex-1">
          <Search className="pointer-events-none absolute top-1/2 left-3 h-4 w-4 -translate-y-1/2 text-slate-400" />
          <input
            type="search"
            value={keywordInput}
            onChange={(e) => setKeywordInput(e.target.value)}
            maxLength={64}
            placeholder="搜索录入原文或归一化词…"
            className="w-full rounded-lg border border-slate-200 bg-white py-2 pr-3 pl-9 text-sm outline-none focus:border-brand-500 dark:border-slate-700 dark:bg-slate-800"
          />
        </div>

        <select
          aria-label="筛选敏感词分类"
          value={categoryFilter}
          onChange={(e) => {
            setCategoryFilter(
              e.target.value as 'ALL' | SensitiveWordCategory,
            );
            setPage(1);
          }}
          className="rounded-lg border border-slate-200 bg-white px-3 py-2 text-sm dark:border-slate-700 dark:bg-slate-800"
        >
          <option value="ALL">全部分类</option>
          {SENSITIVE_WORD_CATEGORY_OPTIONS.map((opt) => (
            <option key={opt.value} value={opt.value}>
              {opt.label}
            </option>
          ))}
        </select>

        <select
          aria-label="筛选匹配模式"
          value={matchModeFilter}
          onChange={(e) => {
            setMatchModeFilter(
              e.target.value as 'ALL' | SensitiveWordMatchMode,
            );
            setPage(1);
          }}
          className="rounded-lg border border-slate-200 bg-white px-3 py-2 text-sm dark:border-slate-700 dark:bg-slate-800"
        >
          <option value="ALL">全部匹配模式</option>
          <option value="CONTAINS">子串包含（CONTAINS）</option>
          <option value="WHOLE_WORD">整词边界（WHOLE_WORD）</option>
        </select>

        <select
          aria-label="筛选词条启用状态"
          value={activeFilter}
          onChange={(e) => {
            setActiveFilter(e.target.value as ActiveFilter);
            setPage(1);
          }}
          className="rounded-lg border border-slate-200 bg-white px-3 py-2 text-sm dark:border-slate-700 dark:bg-slate-800"
        >
          <option value="ALL">全部状态</option>
          <option value="ACTIVE">仅启用中</option>
          <option value="INACTIVE">仅已停用</option>
        </select>

        <button
          type="submit"
          className="rounded-lg bg-slate-900 px-4 py-2 text-sm font-medium text-white hover:bg-slate-800 dark:bg-slate-100 dark:text-slate-900"
        >
          筛选
        </button>
      </form>

      {/* 多选批量操作条 */}
      {selectedIds.length > 0 && (
        <div className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-brand-200 bg-brand-50/70 px-4 py-2.5 text-sm dark:border-brand-900/50 dark:bg-brand-950/30">
          <span className="font-medium text-brand-800 dark:text-brand-200">
            已选中 {selectedIds.length} 条词条（单批上限 200 条）
          </span>
          <div className="flex flex-wrap items-center gap-2">
            <button
              type="button"
              onClick={() => setBulkModal({ active: true, ids: selectedIds })}
              className="rounded-lg bg-emerald-600 px-3 py-1.5 text-xs font-medium text-white hover:bg-emerald-700"
            >
              批量启用
            </button>
            <button
              type="button"
              onClick={() => setBulkModal({ active: false, ids: selectedIds })}
              className="rounded-lg bg-amber-600 px-3 py-1.5 text-xs font-medium text-white hover:bg-amber-700"
            >
              批量停用
            </button>
            <button
              type="button"
              onClick={() => setSelectedIds([])}
              className="rounded-lg border border-slate-300 bg-white px-2.5 py-1.5 text-xs text-slate-600 hover:bg-slate-50 dark:border-slate-700 dark:bg-slate-900 dark:text-slate-300"
            >
              取消选择
            </button>
          </div>
        </div>
      )}

      {listQuery.isLoading ? (
        <ListSkeleton rows={6} />
      ) : listQuery.isError ? (
        <ErrorState
          message="加载敏感词列表失败"
          onRetry={() => void listQuery.refetch()}
        />
      ) : items.length === 0 ? (
        <EmptyState
          title="没有匹配的词条"
          description="尝试清空搜索条件，或新增一条敏感词规则。"
        />
      ) : (
        <div className="overflow-hidden rounded-xl border border-slate-200 bg-white dark:border-slate-800 dark:bg-slate-900">
          <div className="overflow-x-auto">
            <table className="w-full text-left text-sm">
              <thead className="border-b border-slate-200 bg-slate-50/70 text-xs text-slate-500 dark:border-slate-800 dark:bg-slate-800/40 dark:text-slate-400">
                <tr>
                  <th className="w-10 px-4 py-3">
                    <input
                      type="checkbox"
                      aria-label="全选当前页词条"
                      checked={allCurrentSelected}
                      onChange={toggleSelectAll}
                      className="h-4 w-4 rounded border-slate-300 text-brand-600"
                    />
                  </th>
                  <th className="px-4 py-3 font-medium">词条与归一化形态</th>
                  <th className="px-4 py-3 font-medium">分类</th>
                  <th className="px-4 py-3 font-medium">匹配模式</th>
                  <th className="px-4 py-3 font-medium">状态 / 来源</th>
                  <th className="px-4 py-3 font-medium">备注</th>
                  <th className="px-4 py-3 text-right font-medium">操作</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100 dark:divide-slate-800">
                {items.map((item) => {
                  const catMeta = SENSITIVE_WORD_CATEGORY_META[
                    item.category
                  ] ?? {
                    label: item.category,
                    badgeClass:
                      'bg-slate-100 text-slate-700 dark:bg-slate-800 dark:text-slate-300',
                  };
                  return (
                    <tr
                      key={item.id}
                      className={cn(
                        'transition hover:bg-slate-50/60 dark:hover:bg-slate-800/30',
                        !item.active && 'opacity-70',
                      )}
                    >
                      <td className="px-4 py-3">
                        <input
                          type="checkbox"
                          aria-label={`选择词条 ${item.word}`}
                          checked={selectedSet.has(item.id)}
                          onChange={() => toggleRow(item.id)}
                          className="h-4 w-4 rounded border-slate-300 text-brand-600"
                        />
                      </td>
                      <td className="px-4 py-3">
                        <div className="font-medium text-slate-900 dark:text-slate-100">
                          {item.word}
                        </div>
                        <div className="mt-0.5 font-mono text-[11px] text-slate-400">
                          归一化：{item.normalizedWord}
                        </div>
                      </td>
                      <td className="px-4 py-3">
                        <span
                          className={cn(
                            'inline-flex rounded-full px-2 py-0.5 text-[11px] font-medium',
                            catMeta.badgeClass,
                          )}
                        >
                          {catMeta.label}
                        </span>
                      </td>
                      <td className="px-4 py-3 text-xs text-slate-600 dark:text-slate-300">
                        {SENSITIVE_WORD_MATCH_MODE_LABELS[
                          item.matchMode as SensitiveWordMatchMode
                        ] ?? item.matchMode}
                      </td>
                      <td className="px-4 py-3">
                        <div className="flex flex-wrap items-center gap-1.5">
                          <span
                            className={cn(
                              'rounded-full px-2 py-0.5 text-[11px] font-medium',
                              item.active
                                ? 'bg-emerald-50 text-emerald-700 dark:bg-emerald-950/60 dark:text-emerald-300'
                                : 'bg-slate-200 text-slate-600 dark:bg-slate-800 dark:text-slate-400',
                            )}
                          >
                            {item.active ? '启用中' : '已停用'}
                          </span>
                          <span className="text-[11px] text-slate-400">
                            {SENSITIVE_WORD_SOURCE_LABELS[item.source] ??
                              item.source}
                          </span>
                        </div>
                        <div className="mt-0.5 text-[11px] text-slate-400">
                          {formatDateTime(item.updatedAt)}
                        </div>
                      </td>
                      <td className="max-w-xs px-4 py-3 text-xs text-slate-500 dark:text-slate-400">
                        {item.remark || '—'}
                      </td>
                      <td className="px-4 py-3">
                        <div className="flex justify-end gap-1.5">
                          <button
                            type="button"
                            onClick={() => setFormModal({ kind: 'edit', item })}
                            className="inline-flex items-center gap-1 rounded-lg border border-slate-200 px-2.5 py-1 text-xs font-medium text-slate-700 hover:bg-slate-50 dark:border-slate-700 dark:text-slate-200 dark:hover:bg-slate-800"
                          >
                            <Edit3 className="h-3 w-3" />
                            编辑
                          </button>
                          {item.active ? (
                            <button
                              type="button"
                              onClick={() => setDeactivateTarget(item)}
                              className="inline-flex items-center gap-1 rounded-lg border border-amber-200 px-2.5 py-1 text-xs font-medium text-amber-700 hover:bg-amber-50 dark:border-amber-900/50 dark:text-amber-300"
                            >
                              <PauseCircle className="h-3 w-3" />
                              停用
                            </button>
                          ) : (
                            <button
                              type="button"
                              disabled={activateMutation.isPending}
                              onClick={() => activateMutation.mutate(item.id)}
                              className="inline-flex items-center gap-1 rounded-lg border border-emerald-200 px-2.5 py-1 text-xs font-medium text-emerald-700 hover:bg-emerald-50 disabled:opacity-50 dark:border-emerald-900/50 dark:text-emerald-300"
                            >
                              <CheckCircle2 className="h-3 w-3" />
                              启用
                            </button>
                          )}
                          <button
                            type="button"
                            onClick={() => setDeleteTarget(item)}
                            className="inline-flex items-center gap-1 rounded-lg border border-rose-200 px-2.5 py-1 text-xs font-medium text-rose-600 hover:bg-rose-50 dark:border-rose-900/50 dark:text-rose-400"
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

      {listQuery.data && (
        <Pagination
          page={listQuery.data.page}
          pageSize={listQuery.data.pageSize}
          total={listQuery.data.total}
          onChange={setPage}
        />
      )}

      {/* 新增 / 编辑词条弹窗 */}
      {formModal &&
        createPortal(
          <div
            className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/50 p-4 backdrop-blur-xs"
            role="dialog"
            aria-modal="true"
            aria-label={formModal.kind === 'create' ? '新增敏感词' : '编辑敏感词'}
            onClick={() => !formSaving && setFormModal(null)}
          >
            <div
              className="w-full max-w-md rounded-xl border border-slate-200 bg-white p-6 shadow-xl dark:border-slate-700 dark:bg-slate-900"
              onClick={(e) => e.stopPropagation()}
            >
              <div className="flex items-start justify-between gap-3">
                <div>
                  <h2 className="text-base font-semibold text-slate-900 dark:text-slate-100">
                    {formModal.kind === 'create' ? '新增敏感词' : '编辑敏感词'}
                  </h2>
                  <p className="mt-0.5 text-xs text-slate-500">
                    提交后本机自动机立即重建并广播新版本号。
                  </p>
                </div>
                <button
                  type="button"
                  onClick={() => setFormModal(null)}
                  disabled={formSaving}
                  aria-label="关闭词条弹窗"
                  className="rounded-lg p-1 text-slate-400 hover:bg-slate-100 dark:hover:bg-slate-800"
                >
                  <X className="h-4 w-4" />
                </button>
              </div>

              <form onSubmit={handleFormSubmit} className="mt-4 space-y-4">
                <div>
                  <label
                    htmlFor="sw-word-input"
                    className="mb-1.5 block text-xs font-medium text-slate-600 dark:text-slate-300"
                  >
                    词条原文（1–64 字符）
                  </label>
                  <input
                    id="sw-word-input"
                    type="text"
                    value={wordInput}
                    onChange={(e) => setWordInput(e.target.value)}
                    maxLength={64}
                    placeholder="输入敏感词原文"
                    className="w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm outline-none focus:border-brand-500 dark:border-slate-700 dark:bg-slate-800"
                  />
                </div>

                <div className="grid grid-cols-2 gap-3">
                  <div>
                    <label
                      htmlFor="sw-category-select"
                      className="mb-1.5 block text-xs font-medium text-slate-600 dark:text-slate-300"
                    >
                      分类
                    </label>
                    <select
                      id="sw-category-select"
                      value={wordCategory}
                      onChange={(e) =>
                        setWordCategory(e.target.value as SensitiveWordCategory)
                      }
                      className="w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm dark:border-slate-700 dark:bg-slate-800"
                    >
                      {SENSITIVE_WORD_CATEGORY_OPTIONS.map((opt) => (
                        <option key={opt.value} value={opt.value}>
                          {opt.label}
                        </option>
                      ))}
                    </select>
                  </div>

                  <div>
                    <label
                      htmlFor="sw-mode-select"
                      className="mb-1.5 block text-xs font-medium text-slate-600 dark:text-slate-300"
                    >
                      匹配模式
                    </label>
                    <select
                      id="sw-mode-select"
                      value={wordMatchMode}
                      onChange={(e) =>
                        setWordMatchMode(
                          e.target.value as SensitiveWordMatchMode,
                        )
                      }
                      className="w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm dark:border-slate-700 dark:bg-slate-800"
                    >
                      <option value="CONTAINS">子串包含</option>
                      <option value="WHOLE_WORD">整词边界</option>
                    </select>
                  </div>
                </div>

                {formModal.kind === 'create' && (
                  <label className="flex items-center gap-2 text-xs text-slate-700 dark:text-slate-300">
                    <input
                      type="checkbox"
                      checked={wordActive}
                      onChange={(e) => setWordActive(e.target.checked)}
                      className="h-4 w-4 rounded border-slate-300 text-brand-600"
                    />
                    <span>立即启用拦截（取消勾选则先入库但不拦截）</span>
                  </label>
                )}

                <div>
                  <label
                    htmlFor="sw-remark-input"
                    className="mb-1.5 block text-xs font-medium text-slate-600 dark:text-slate-300"
                  >
                    管理员备注（选填，≤ 200 字符；清空可置空）
                  </label>
                  <input
                    id="sw-remark-input"
                    type="text"
                    value={wordRemark}
                    onChange={(e) => setWordRemark(e.target.value)}
                    maxLength={200}
                    placeholder="来源工单号或误杀说明…"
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

      {/* 批量导入弹窗 */}
      {importOpen &&
        createPortal(
          <div
            className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/50 p-4 backdrop-blur-xs"
            role="dialog"
            aria-modal="true"
            aria-label="批量导入敏感词"
            onClick={() =>
              !batchImportMutation.isPending && setImportOpen(false)
            }
          >
            <div
              className="flex max-h-[90vh] w-full max-w-lg flex-col rounded-xl border border-slate-200 bg-white shadow-xl dark:border-slate-700 dark:bg-slate-900"
              onClick={(e) => e.stopPropagation()}
            >
              <div className="flex items-start justify-between gap-3 border-b border-slate-200 px-6 py-4 dark:border-slate-800">
                <div>
                  <h2 className="text-base font-semibold text-slate-900 dark:text-slate-100">
                    批量导入敏感词
                  </h2>
                  <p className="mt-0.5 text-xs text-slate-500">
                    每行一个词条（自动忽略空行，单批 1–500 条）；整批在单事务内生效并仅递增一次版本号。
                  </p>
                </div>
                <button
                  type="button"
                  onClick={() => setImportOpen(false)}
                  aria-label="关闭导入弹窗"
                  className="rounded-lg p-1 text-slate-400 hover:bg-slate-100 dark:hover:bg-slate-800"
                >
                  <X className="h-4 w-4" />
                </button>
              </div>

              <form
                onSubmit={handleImportSubmit}
                className="min-h-0 flex-1 space-y-4 overflow-y-auto px-6 py-5"
              >
                <div>
                  <div className="mb-1.5 flex items-center justify-between text-xs font-medium text-slate-600 dark:text-slate-300">
                    <label htmlFor="sw-import-textarea">词条列表</label>
                    <span
                      className={cn(
                        parsedImportWords.length > 500
                          ? 'text-rose-600'
                          : 'text-slate-400',
                      )}
                    >
                      已识别 {parsedImportWords.length} / 500 条
                    </span>
                  </div>
                  <textarea
                    id="sw-import-textarea"
                    rows={6}
                    value={importText}
                    onChange={(e) => setImportText(e.target.value)}
                    placeholder={'每行输入一个敏感词，例如：\nspamword\nbadphrase'}
                    className="w-full rounded-lg border border-slate-300 bg-white px-3 py-2 font-mono text-sm outline-none focus:border-brand-500 dark:border-slate-700 dark:bg-slate-800"
                  />
                </div>

                <div className="grid grid-cols-2 gap-3">
                  <div>
                    <label
                      htmlFor="sw-import-category"
                      className="mb-1 block text-xs font-medium text-slate-600 dark:text-slate-300"
                    >
                      统一分类
                    </label>
                    <select
                      id="sw-import-category"
                      value={importCategory}
                      onChange={(e) =>
                        setImportCategory(
                          e.target.value as SensitiveWordCategory,
                        )
                      }
                      className="w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm dark:border-slate-700 dark:bg-slate-800"
                    >
                      {SENSITIVE_WORD_CATEGORY_OPTIONS.map((opt) => (
                        <option key={opt.value} value={opt.value}>
                          {opt.label}
                        </option>
                      ))}
                    </select>
                  </div>

                  <div>
                    <label
                      htmlFor="sw-import-mode"
                      className="mb-1 block text-xs font-medium text-slate-600 dark:text-slate-300"
                    >
                      统一匹配模式
                    </label>
                    <select
                      id="sw-import-mode"
                      value={importMatchMode}
                      onChange={(e) =>
                        setImportMatchMode(
                          e.target.value as SensitiveWordMatchMode,
                        )
                      }
                      className="w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm dark:border-slate-700 dark:bg-slate-800"
                    >
                      <option value="CONTAINS">子串包含</option>
                      <option value="WHOLE_WORD">整词边界</option>
                    </select>
                  </div>
                </div>

                <label className="flex items-center gap-2 text-xs text-slate-700 dark:text-slate-300">
                  <input
                    type="checkbox"
                    checked={skipDuplicates}
                    onChange={(e) => setSkipDuplicates(e.target.checked)}
                    className="h-4 w-4 rounded border-slate-300 text-brand-600"
                  />
                  <span>跳过库中已存在的归一化词条（取消勾选则冲突时整批拒绝）</span>
                </label>

                <div>
                  <label
                    htmlFor="sw-import-remark"
                    className="mb-1 block text-xs font-medium text-slate-600 dark:text-slate-300"
                  >
                    统一备注（选填，≤ 200 字符）
                  </label>
                  <input
                    id="sw-import-remark"
                    type="text"
                    value={importRemark}
                    onChange={(e) => setImportRemark(e.target.value)}
                    maxLength={200}
                    className="w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm dark:border-slate-700 dark:bg-slate-800"
                  />
                </div>

                {importError && (
                  <p className="text-xs text-rose-600 dark:text-rose-400">
                    {importError}
                  </p>
                )}

                {importResult && (
                  <div className="rounded-lg border border-emerald-200 bg-emerald-50 p-3 text-xs text-emerald-800 dark:border-emerald-900/50 dark:bg-emerald-950/40 dark:text-emerald-300">
                    导入完成：提交 {importResult.submitted} 条 · 新增导入{' '}
                    <strong>{importResult.imported}</strong> 条 · 跳过已存在{' '}
                    <strong>{importResult.skipped}</strong> 条 · 当前版本号{' '}
                    <span className="font-mono">v{importResult.version}</span>
                  </div>
                )}

                <div className="flex justify-end gap-2">
                  <button
                    type="button"
                    onClick={() => setImportOpen(false)}
                    className="rounded-lg border border-slate-300 px-4 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50 dark:border-slate-600 dark:text-slate-200"
                  >
                    关闭
                  </button>
                  <button
                    type="submit"
                    disabled={batchImportMutation.isPending}
                    className="rounded-lg bg-brand-600 px-4 py-2 text-sm font-medium text-white hover:bg-brand-700 disabled:opacity-50"
                  >
                    {batchImportMutation.isPending ? '导入中…' : '开始导入'}
                  </button>
                </div>
              </form>
            </div>
          </div>,
          document.body,
        )}

      {/* 词库试测抽屉 / 弹窗 */}
      {dryRunOpen &&
        createPortal(
          <div
            className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/50 p-4 backdrop-blur-xs"
            role="dialog"
            aria-modal="true"
            aria-label="敏感词词库试测"
            onClick={() => !dryRunMutation.isPending && setDryRunOpen(false)}
          >
            <div
              className="w-full max-w-lg rounded-xl border border-slate-200 bg-white p-6 shadow-xl dark:border-slate-700 dark:bg-slate-900"
              onClick={(e) => e.stopPropagation()}
            >
              <div className="flex items-start justify-between gap-3">
                <div>
                  <h2 className="flex items-center gap-2 text-base font-semibold text-slate-900 dark:text-slate-100">
                    <FlaskConical className="h-4 w-4 text-sky-600" />
                    敏感词词库试测（Dry-Run）
                  </h2>
                  <p className="mt-0.5 text-xs text-slate-500">
                    只读诊断（不落库、不写日志），用于验证规则配置能否拦截样本，保密口径不回显具体命中词明文。
                  </p>
                </div>
                <button
                  type="button"
                  onClick={() => setDryRunOpen(false)}
                  aria-label="关闭试测弹窗"
                  className="rounded-lg p-1 text-slate-400 hover:bg-slate-100 dark:hover:bg-slate-800"
                >
                  <X className="h-4 w-4" />
                </button>
              </div>

              <form onSubmit={handleDryRunSubmit} className="mt-4 space-y-4">
                <div>
                  <label
                    htmlFor="sw-dryrun-textarea"
                    className="mb-1.5 block text-xs font-medium text-slate-600 dark:text-slate-300"
                  >
                    待测文本（1–5000 字符）
                  </label>
                  <textarea
                    id="sw-dryrun-textarea"
                    rows={5}
                    value={dryRunText}
                    onChange={(e) => setDryRunText(e.target.value)}
                    maxLength={5000}
                    placeholder="粘贴待测试文本内容…"
                    className="w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm outline-none focus:border-brand-500 dark:border-slate-700 dark:bg-slate-800"
                  />
                </div>

                {dryRunError && (
                  <p className="text-xs text-rose-600 dark:text-rose-400">
                    {dryRunError}
                  </p>
                )}

                {dryRunResult && (
                  <div
                    className={cn(
                      'space-y-2 rounded-xl border p-3.5 text-xs',
                      dryRunResult.hit
                        ? 'border-rose-200 bg-rose-50 text-rose-800 dark:border-rose-900/50 dark:bg-rose-950/30 dark:text-rose-200'
                        : 'border-emerald-200 bg-emerald-50 text-emerald-800 dark:border-emerald-900/50 dark:bg-emerald-950/30 dark:text-emerald-200',
                    )}
                  >
                    <div className="flex items-center justify-between font-semibold">
                      <span>
                        {dryRunResult.hit
                          ? '命中违规规则（将被拦截）'
                          : '未命中敏感词规则（允许发布）'}
                      </span>
                      <span className="font-mono text-[11px] opacity-80">
                        生效 {dryRunResult.matcherWordCount} 词 · 动态版 v
                        {dryRunResult.dynamicVersion}
                      </span>
                    </div>

                    {dryRunResult.hit && (
                      <div className="flex flex-wrap items-center gap-1.5 pt-1">
                        <span>命中分类：</span>
                        {dryRunResult.matchedCategories.length === 0 ? (
                          <span className="opacity-85">
                            静态环境变量基线词条（无动态分类）
                          </span>
                        ) : (
                          dryRunResult.matchedCategories.map((cat) => (
                            <span
                              key={cat}
                              className="rounded-full bg-white/80 px-2 py-0.5 font-medium text-rose-700 dark:bg-slate-900/70 dark:text-rose-300"
                            >
                              {SENSITIVE_WORD_CATEGORY_META[cat]?.label ?? cat}
                            </span>
                          ))
                        )}
                      </div>
                    )}
                  </div>
                )}

                <div className="flex justify-end gap-2">
                  <button
                    type="button"
                    onClick={() => setDryRunOpen(false)}
                    className="rounded-lg border border-slate-300 px-4 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50 dark:border-slate-600 dark:text-slate-200"
                  >
                    关闭
                  </button>
                  <button
                    type="submit"
                    disabled={dryRunMutation.isPending}
                    className="rounded-lg bg-brand-600 px-4 py-2 text-sm font-medium text-white hover:bg-brand-700 disabled:opacity-50"
                  >
                    {dryRunMutation.isPending ? '检测中…' : '立即试测'}
                  </button>
                </div>
              </form>
            </div>
          </div>,
          document.body,
        )}

      {/* 单条停用原因弹窗 */}
      <ContentModerationModal
        open={Boolean(deactivateTarget)}
        title={
          deactivateTarget
            ? `停用敏感词「${deactivateTarget.word}」`
            : '停用敏感词'
        }
        description="停用后不参与内容拦截但保留记录（仍占用归一化唯一键），可填写误杀原因写入审计日志。"
        confirmText="确认停用"
        required={false}
        loading={deactivateMutation.isPending}
        onConfirm={(reason) =>
          deactivateTarget &&
          deactivateMutation.mutate({ id: deactivateTarget.id, reason })
        }
        onCancel={() => setDeactivateTarget(null)}
      />

      {/* 批量启停原因弹窗 */}
      <ContentModerationModal
        open={Boolean(bulkModal)}
        title={
          bulkModal
            ? `${bulkModal.active ? '批量启用' : '批量停用'} ${bulkModal.ids.length} 条敏感词`
            : ''
        }
        description="仅状态真正发生翻转的词条计入变更，并同步刷新词库版本与广播。"
        confirmText={bulkModal?.active ? '确认批量启用' : '确认批量停用'}
        danger={!bulkModal?.active}
        required={false}
        loading={batchStatusMutation.isPending}
        onConfirm={(reason) =>
          bulkModal &&
          batchStatusMutation.mutate({
            ids: bulkModal.ids,
            active: bulkModal.active,
            reason: reason || null,
          })
        }
        onCancel={() => setBulkModal(null)}
      />

      {/* 删除词条二次确认 */}
      <ConfirmDialog
        open={Boolean(deleteTarget)}
        danger
        title={
          deleteTarget ? `确认删除词条「${deleteTarget.word}」` : ''
        }
        description="物理删除后将释放归一化唯一键（之后可重新录入）并立即重建本机匹配内核。"
        confirmText="确认删除"
        loading={deleteMutation.isPending}
        onConfirm={() =>
          deleteTarget && deleteMutation.mutate(deleteTarget.id)
        }
        onCancel={() => setDeleteTarget(null)}
      />
    </div>
  );
}
