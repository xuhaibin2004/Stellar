import { useState } from 'react';
import { Link } from 'react-router-dom';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import {
  AlertCircle,
  Bot,
  Download,
  FileSearch,
  Search,
} from 'lucide-react';
import { exportAdminLogs, listAdminLogs } from '@/api/adminOps';
import { EmptyState } from '@/components/common/EmptyState';
import { ErrorState, ListSkeleton } from '@/components/common/LoadingSkeleton';
import { Pagination } from '@/components/content/Pagination';
import type {
  AdminLogExportFormat,
  AdminLogQuery,
  AdminLogStatusQuery,
  ModerationLogTargetType,
} from '@/types/adminOps';
import {
  ADMIN_LOG_ACTION_GROUPS,
  ADMIN_LOG_ACTION_LABELS,
  ADMIN_LOG_STATUS_META,
  MODERATION_TARGET_TYPE_LABELS,
  MODERATION_TARGET_TYPE_OPTIONS,
} from '@/utils/adminLabels';
import { formatDateTime, toIsoSecondPrecision } from '@/utils/format';
import { cn } from '@/utils/cn';
import { toast } from 'sonner';

const STATUS_OPTIONS: { value: AdminLogStatusQuery; label: string }[] = [
  { value: 'ALL', label: '全部状态（含失败/未知）' },
  { value: 'SUCCESS', label: '仅成功（SUCCESS）' },
  { value: 'FAILED', label: '仅失败（FAILED）' },
  { value: 'UNKNOWN', label: '仅状态未知（UNKNOWN）' },
  { value: 'PENDING', label: '仅执行中（PENDING）' },
];

const MAX_EXPORT_WINDOW_MS = 90 * 24 * 60 * 60 * 1000;

function resolveTargetLink(
  targetType: string,
  targetId: string,
): string | null {
  if (!targetId || targetId === '0') return null;
  switch (targetType) {
    case 'POST':
      return `/posts/${targetId}`;
    case 'QUESTION':
      return `/questions/${targetId}`;
    case 'USER':
      return `/users/${targetId}`;
    case 'TAG':
      return `/tags/${targetId}`;
    default:
      return null;
  }
}

/** 治理操作审计日志多维筛选与流式导出页：/admin/logs（仅 ADMIN）。 */
export function AdminLogsPage() {
  const queryClient = useQueryClient();

  const [statusInput, setStatusInput] = useState<AdminLogStatusQuery>('ALL');
  const [actionInput, setActionInput] = useState('ALL');
  const [targetTypeInput, setTargetTypeInput] = useState<
    'ALL' | ModerationLogTargetType
  >('ALL');
  const [targetIdInput, setTargetIdInput] = useState('');
  const [operatorIdInput, setOperatorIdInput] = useState('');
  const [fromInput, setFromInput] = useState('');
  const [toInput, setToInput] = useState('');
  const [validationError, setValidationError] = useState('');
  const [exportingFormat, setExportingFormat] =
    useState<AdminLogExportFormat | null>(null);

  const [appliedQuery, setAppliedQuery] = useState<AdminLogQuery>({
    status: 'ALL',
    page: 1,
    pageSize: 10,
  });

  const logsQuery = useQuery({
    queryKey: ['admin-logs', appliedQuery],
    queryFn: () => listAdminLogs(appliedQuery),
  });

  const handleTargetTypeChange = (
    next: 'ALL' | ModerationLogTargetType,
  ) => {
    setTargetTypeInput(next);
    if (next === 'ALL') {
      setTargetIdInput('');
    }
  };

  /** 校验当前筛选栏并产出查询对象，供列表查询与导出共用。 */
  const buildValidatedFilter = (forExport = false): AdminLogQuery | null => {
    const trimmedOp = operatorIdInput.trim();
    if (trimmedOp && (!/^\d+$/.test(trimmedOp) || Number(trimmedOp) < 0)) {
      setValidationError('操作人 ID 须为非负整数（0 表示系统自动）');
      return null;
    }

    const hasTargetType = targetTypeInput !== 'ALL';
    const trimmedTargetId = targetIdInput.trim();
    if (trimmedTargetId) {
      if (!hasTargetType) {
        setValidationError('按目标 ID 筛选必须同时指定目标类型');
        return null;
      }
      if (!/^\d+$/.test(trimmedTargetId) || Number(trimmedTargetId) <= 0) {
        setValidationError('目标 ID 须为正整数');
        return null;
      }
    }

    const fromIso = toIsoSecondPrecision(fromInput);
    const toIso = toIsoSecondPrecision(toInput);
    if (fromIso && toIso) {
      const fromMs = new Date(fromIso).getTime();
      const toMs = new Date(toIso).getTime();
      if (fromMs > toMs) {
        setValidationError('开始时间不能晚于结束时间');
        return null;
      }
      if (forExport && toMs - fromMs > MAX_EXPORT_WINDOW_MS) {
        setValidationError('单次导出时间跨度不能超过 90 天，请缩小时间范围分批导出');
        return null;
      }
    }

    setValidationError('');
    return {
      action: actionInput !== 'ALL' ? actionInput : undefined,
      operatorId: trimmedOp || undefined,
      targetType: targetTypeInput,
      targetId: hasTargetType && trimmedTargetId ? trimmedTargetId : undefined,
      status: statusInput,
      from: fromIso,
      to: toIso,
    };
  };

  const handleSearch = (e: React.FormEvent) => {
    e.preventDefault();
    const filter = buildValidatedFilter(false);
    if (!filter) return;
    setAppliedQuery({
      ...filter,
      page: 1,
      pageSize: 10,
    });
  };

  const handleReset = () => {
    setStatusInput('ALL');
    setActionInput('ALL');
    setTargetTypeInput('ALL');
    setTargetIdInput('');
    setOperatorIdInput('');
    setFromInput('');
    setToInput('');
    setValidationError('');
    setAppliedQuery({ status: 'ALL', page: 1, pageSize: 10 });
  };

  const handleExport = async (format: AdminLogExportFormat) => {
    const filter = buildValidatedFilter(true);
    if (!filter) return;
    setExportingFormat(format);
    try {
      const result = await exportAdminLogs({ ...filter, format });
      const countText =
        result.exportCount !== null ? `（共 ${result.exportCount} 行）` : '';
      toast.success(`开始下载 ${result.filename}${countText}`);
      if (result.truncated) {
        toast.warning(
          '本次命中日志超出单次 10,000 行导出上限，已按最新 10,000 行截断；请缩小时间窗分批导出。',
        );
      }
      void queryClient.invalidateQueries({ queryKey: ['admin-logs'] });
    } catch (error) {
      toast.error(error instanceof Error ? error.message : '导出日志失败');
    } finally {
      setExportingFormat(null);
    }
  };

  const items = logsQuery.data?.list ?? [];

  return (
    <div className="space-y-5">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="flex items-center gap-2 text-xl font-semibold text-slate-900 dark:text-slate-100">
            <FileSearch className="h-5 w-5 text-brand-600 dark:text-brand-400" />
            治理操作审计日志
          </h1>
          <p className="mt-1 text-xs text-slate-500 dark:text-slate-400">
            全站治理动作只读不可篡改记录（导出未传时间窗时默认近 30 天、单次上限 10,000 行并写入导出审计）。
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          <button
            type="button"
            disabled={exportingFormat !== null}
            onClick={() => void handleExport('csv')}
            className="inline-flex items-center gap-1.5 rounded-lg border border-slate-300 bg-white px-3 py-2 text-xs font-medium text-slate-700 hover:bg-slate-50 disabled:opacity-50 dark:border-slate-700 dark:bg-slate-900 dark:text-slate-200 dark:hover:bg-slate-800"
          >
            <Download className="h-3.5 w-3.5 text-emerald-600" />
            {exportingFormat === 'csv' ? '导出 CSV 中…' : '导出 CSV'}
          </button>
          <button
            type="button"
            disabled={exportingFormat !== null}
            onClick={() => void handleExport('jsonl')}
            className="inline-flex items-center gap-1.5 rounded-lg border border-slate-300 bg-white px-3 py-2 text-xs font-medium text-slate-700 hover:bg-slate-50 disabled:opacity-50 dark:border-slate-700 dark:bg-slate-900 dark:text-slate-200 dark:hover:bg-slate-800"
          >
            <Download className="h-3.5 w-3.5 text-sky-600" />
            {exportingFormat === 'jsonl' ? '导出 JSONL 中…' : '导出 JSONL'}
          </button>
        </div>
      </div>

      {/* 多维筛选面板 */}
      <form
        onSubmit={handleSearch}
        className="space-y-3 rounded-xl border border-slate-200 bg-white p-4 dark:border-slate-800 dark:bg-slate-900"
      >
        <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-3">
          <div>
            <label
              htmlFor="log-status-select"
              className="mb-1 block text-xs font-medium text-slate-600 dark:text-slate-300"
            >
              执行状态
            </label>
            <select
              id="log-status-select"
              value={statusInput}
              onChange={(e) =>
                setStatusInput(e.target.value as AdminLogStatusQuery)
              }
              className="w-full rounded-lg border border-slate-200 bg-white px-3 py-2 text-sm dark:border-slate-700 dark:bg-slate-800"
            >
              {STATUS_OPTIONS.map((opt) => (
                <option key={opt.value} value={opt.value}>
                  {opt.label}
                </option>
              ))}
            </select>
          </div>

          <div>
            <label
              htmlFor="log-action-select"
              className="mb-1 block text-xs font-medium text-slate-600 dark:text-slate-300"
            >
              治理动作（按类别或精确动作）
            </label>
            <select
              id="log-action-select"
              value={actionInput}
              onChange={(e) => setActionInput(e.target.value)}
              className="w-full rounded-lg border border-slate-200 bg-white px-3 py-2 text-sm dark:border-slate-700 dark:bg-slate-800"
            >
              <option value="ALL">全部动作</option>
              {ADMIN_LOG_ACTION_GROUPS.map((group) => (
                <optgroup key={group.groupLabel} label={group.groupLabel}>
                  {group.options.map((opt) => (
                    <option key={opt.value} value={opt.value}>
                      {opt.label}
                    </option>
                  ))}
                </optgroup>
              ))}
            </select>
          </div>

          <div>
            <div className="mb-1 flex items-center justify-between text-xs font-medium text-slate-600 dark:text-slate-300">
              <label htmlFor="log-operator-id-input">
                操作人 ID（0 = 系统自动）
              </label>
              <button
                type="button"
                onClick={() => setOperatorIdInput('0')}
                className="text-[11px] text-brand-600 hover:underline dark:text-brand-400"
              >
                填 0（系统任务）
              </button>
            </div>
            <input
              id="log-operator-id-input"
              type="text"
              value={operatorIdInput}
              onChange={(e) => setOperatorIdInput(e.target.value)}
              placeholder="如 100 或 0"
              className="w-full rounded-lg border border-slate-200 bg-white px-3 py-2 font-mono text-sm outline-none focus:border-brand-500 dark:border-slate-700 dark:bg-slate-800"
            />
          </div>

          <div>
            <label
              htmlFor="log-target-type-select"
              className="mb-1 block text-xs font-medium text-slate-600 dark:text-slate-300"
            >
              目标类型
            </label>
            <select
              id="log-target-type-select"
              value={targetTypeInput}
              onChange={(e) =>
                handleTargetTypeChange(
                  e.target.value as 'ALL' | ModerationLogTargetType,
                )
              }
              className="w-full rounded-lg border border-slate-200 bg-white px-3 py-2 text-sm dark:border-slate-700 dark:bg-slate-800"
            >
              <option value="ALL">全部目标类型</option>
              {MODERATION_TARGET_TYPE_OPTIONS.map((opt) => (
                <option key={opt.value} value={opt.value}>
                  {opt.label}
                </option>
              ))}
            </select>
          </div>

          <div>
            <label
              htmlFor="log-target-id-input"
              className="mb-1 block text-xs font-medium text-slate-600 dark:text-slate-300"
            >
              目标 ID（须先选定目标类型）
            </label>
            <input
              id="log-target-id-input"
              type="text"
              disabled={targetTypeInput === 'ALL'}
              value={targetIdInput}
              onChange={(e) => setTargetIdInput(e.target.value)}
              placeholder={
                targetTypeInput === 'ALL'
                  ? '请先选择上方目标类型'
                  : '输入正整数目标 ID'
              }
              className="w-full rounded-lg border border-slate-200 bg-white px-3 py-2 font-mono text-sm outline-none focus:border-brand-500 disabled:cursor-not-allowed disabled:bg-slate-100 disabled:text-slate-400 dark:border-slate-700 dark:bg-slate-800 dark:disabled:bg-slate-800/60"
            />
          </div>

          <div className="grid grid-cols-2 gap-2">
            <div>
              <label
                htmlFor="log-from-input"
                className="mb-1 block text-xs font-medium text-slate-600 dark:text-slate-300"
              >
                开始时间
              </label>
              <input
                id="log-from-input"
                type="datetime-local"
                value={fromInput}
                onChange={(e) => setFromInput(e.target.value)}
                className="w-full rounded-lg border border-slate-200 bg-white px-2.5 py-2 text-xs dark:border-slate-700 dark:bg-slate-800"
              />
            </div>
            <div>
              <label
                htmlFor="log-to-input"
                className="mb-1 block text-xs font-medium text-slate-600 dark:text-slate-300"
              >
                结束时间
              </label>
              <input
                id="log-to-input"
                type="datetime-local"
                value={toInput}
                onChange={(e) => setToInput(e.target.value)}
                className="w-full rounded-lg border border-slate-200 bg-white px-2.5 py-2 text-xs dark:border-slate-700 dark:bg-slate-800"
              />
            </div>
          </div>
        </div>

        {validationError && (
          <div className="flex items-center gap-2 rounded-lg border border-rose-200 bg-rose-50 px-3 py-2 text-xs text-rose-700 dark:border-rose-900/50 dark:bg-rose-950/30 dark:text-rose-300">
            <AlertCircle className="h-4 w-4 shrink-0" />
            {validationError}
          </div>
        )}

        <div className="flex justify-end gap-2">
          <button
            type="button"
            onClick={handleReset}
            className="rounded-lg border border-slate-200 px-3.5 py-1.5 text-sm font-medium text-slate-600 hover:bg-slate-50 dark:border-slate-700 dark:text-slate-300 dark:hover:bg-slate-800"
          >
            重置条件
          </button>
          <button
            type="submit"
            className="inline-flex items-center gap-1.5 rounded-lg bg-slate-900 px-4 py-1.5 text-sm font-medium text-white hover:bg-slate-800 dark:bg-slate-100 dark:text-slate-900"
          >
            <Search className="h-3.5 w-3.5" />
            查询日志
          </button>
        </div>
      </form>

      {logsQuery.isLoading ? (
        <ListSkeleton rows={6} />
      ) : logsQuery.isError ? (
        <ErrorState
          message="加载审计日志失败"
          onRetry={() => void logsQuery.refetch()}
        />
      ) : items.length === 0 ? (
        <EmptyState
          title="没有符合条件的审计记录"
          description="请尝试放宽时间窗口或调整动作/状态筛选条件。"
        />
      ) : (
        <div className="overflow-hidden rounded-xl border border-slate-200 bg-white dark:border-slate-800 dark:bg-slate-900">
          <ul className="divide-y divide-slate-100 dark:divide-slate-800">
            {items.map((row) => {
              const statusKey = row.status ?? 'SUCCESS';
              const statusMeta = ADMIN_LOG_STATUS_META[statusKey] ?? {
                label: statusKey,
                badgeClass:
                  'bg-slate-100 text-slate-700 dark:bg-slate-800 dark:text-slate-300',
              };
              const isAnomaly =
                statusKey === 'FAILED' || statusKey === 'UNKNOWN';
              const isSystem = String(row.operator.id) === '0';
              const targetHref = resolveTargetLink(
                row.targetType,
                String(row.targetId),
              );

              return (
                <li
                  key={row.id}
                  className={cn(
                    'space-y-1.5 p-4 text-sm',
                    statusKey === 'FAILED'
                      ? 'bg-rose-50/40 dark:bg-rose-950/20'
                      : statusKey === 'UNKNOWN'
                        ? 'bg-amber-50/40 dark:bg-amber-950/20'
                        : '',
                  )}
                >
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <div className="flex flex-wrap items-center gap-2">
                      <span
                        className={cn(
                          'rounded-full px-2 py-0.5 text-[11px] font-medium',
                          statusMeta.badgeClass,
                        )}
                      >
                        {statusMeta.label}
                      </span>
                      <span className="font-semibold text-slate-900 dark:text-slate-100">
                        {ADMIN_LOG_ACTION_LABELS[row.action] ?? row.action}
                      </span>
                      <span className="font-mono text-xs text-slate-400">
                        ({row.action})
                      </span>
                      <span className="rounded bg-slate-100 px-1.5 py-0.5 font-mono text-[11px] text-slate-700 dark:bg-slate-800 dark:text-slate-300">
                        {MODERATION_TARGET_TYPE_LABELS[row.targetType] ??
                          row.targetType}
                        :{' '}
                        {targetHref ? (
                          <Link
                            to={targetHref}
                            className="text-brand-600 hover:underline dark:text-brand-400"
                          >
                            #{row.targetId}
                          </Link>
                        ) : (
                          `#${row.targetId}`
                        )}
                      </span>
                    </div>

                    <div className="flex items-center gap-3 text-xs text-slate-400">
                      <span>日志 #{row.id}</span>
                      <time dateTime={row.createdAt}>
                        {formatDateTime(row.createdAt)}
                      </time>
                    </div>
                  </div>

                  <div className="flex flex-wrap items-center gap-x-4 gap-y-1 text-xs text-slate-600 dark:text-slate-300">
                    <span className="inline-flex items-center gap-1">
                      操作人：
                      {isSystem ? (
                        <span className="inline-flex items-center gap-1 rounded bg-slate-100 px-1.5 py-0.5 text-[11px] font-medium text-slate-700 dark:bg-slate-800 dark:text-slate-200">
                          <Bot className="h-3 w-3" />
                          {row.operator.nickname || '系统自动'}（#0）
                        </span>
                      ) : (
                        <Link
                          to={`/users/${row.operator.id}`}
                          className="font-medium text-brand-600 hover:underline dark:text-brand-400"
                        >
                          {row.operator.nickname ?? `用户 #${row.operator.id}`}
                        </Link>
                      )}
                    </span>

                    {row.detail && (
                      <span className="break-all text-slate-600 dark:text-slate-300">
                        摘要：{row.detail}
                      </span>
                    )}
                  </div>

                  {row.error && (
                    <p
                      className={cn(
                        'rounded-lg px-2.5 py-1.5 text-xs',
                        isAnomaly
                          ? 'bg-rose-100/70 text-rose-700 dark:bg-rose-950/60 dark:text-rose-300'
                          : 'bg-slate-100 text-slate-600 dark:bg-slate-800 dark:text-slate-300',
                      )}
                    >
                      异常原因：{row.error}
                    </p>
                  )}
                </li>
              );
            })}
          </ul>
        </div>
      )}

      {logsQuery.data && (
        <Pagination
          page={logsQuery.data.page}
          pageSize={logsQuery.data.pageSize}
          total={logsQuery.data.total}
          onChange={(nextPage) =>
            setAppliedQuery((prev) => ({ ...prev, page: nextPage }))
          }
        />
      )}
    </div>
  );
}
