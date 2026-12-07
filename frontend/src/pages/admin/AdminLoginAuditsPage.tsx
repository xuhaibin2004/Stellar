import { useState } from 'react';
import { Link } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { AlertCircle, Search, ShieldCheck } from 'lucide-react';
import { listAdminLoginAudits } from '@/api/adminUser';
import { EmptyState } from '@/components/common/EmptyState';
import { ErrorState, ListSkeleton } from '@/components/common/LoadingSkeleton';
import { Pagination } from '@/components/content/Pagination';
import type {
  AdminLoginAuditQuery,
  AdminLoginAuditResult,
} from '@/types/admin';
import { LOGIN_AUDIT_RESULT_META } from '@/utils/adminLabels';
import { formatDateTime } from '@/utils/format';
import { cn } from '@/utils/cn';

const RESULT_OPTIONS: { value: AdminLoginAuditResult | ''; label: string }[] = [
  { value: '', label: '全部结果' },
  { value: 'SUCCESS', label: '登录成功' },
  { value: 'FAILED', label: '登录失败' },
  { value: 'BLOCKED', label: '登录被拦截' },
  { value: 'CHALLENGE', label: '等待两步验证' },
  { value: 'RATE_LIMITED', label: '触发限流' },
];

function toIsoSecondPrecision(localDt: string): string | undefined {
  if (!localDt) return undefined;
  return localDt.length === 16 ? `${localDt}:00` : localDt;
}

/** 全站登录审计检索页：/admin/login-audits（仅 ADMIN）。 */
export function AdminLoginAuditsPage() {
  const [userIdInput, setUserIdInput] = useState('');
  const [unmatchedOnly, setUnmatchedOnly] = useState(false);
  const [resultInput, setResultInput] = useState<AdminLoginAuditResult | ''>(
    '',
  );
  const [reasonInput, setReasonInput] = useState('');
  const [clientIpInput, setClientIpInput] = useState('');
  const [accountMaskedInput, setAccountMaskedInput] = useState('');
  const [fromInput, setFromInput] = useState('');
  const [toInput, setToInput] = useState('');
  const [validationError, setValidationError] = useState('');

  const [appliedQuery, setAppliedQuery] = useState<AdminLoginAuditQuery>({
    page: 1,
    pageSize: 10,
    unmatchedOnly: false,
  });

  const auditsQuery = useQuery({
    queryKey: ['admin-login-audits', appliedQuery],
    queryFn: () => listAdminLoginAudits(appliedQuery),
  });

  const handleUnmatchedToggle = (checked: boolean) => {
    setUnmatchedOnly(checked);
    if (checked) {
      setUserIdInput('');
    }
  };

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    const masked = accountMaskedInput.trim();
    if (
      masked &&
      (masked.includes('%') || masked.includes('_') || masked.includes('\\'))
    ) {
      setValidationError('脱敏账号不支持通配符 % / _ / \\，仅支持精确或右前缀匹配');
      return;
    }
    const uid = userIdInput.trim();
    if (!unmatchedOnly && uid && !/^\d+$/.test(uid)) {
      setValidationError('用户 ID 须为正整数');
      return;
    }
    if (fromInput && toInput && fromInput > toInput) {
      setValidationError('开始时间不能晚于结束时间');
      return;
    }
    setValidationError('');
    setAppliedQuery({
      userId: unmatchedOnly ? undefined : uid || undefined,
      unmatchedOnly,
      result: resultInput || undefined,
      reason: reasonInput.trim() || undefined,
      clientIp: clientIpInput.trim() || undefined,
      accountMasked: masked || undefined,
      from: toIsoSecondPrecision(fromInput),
      to: toIsoSecondPrecision(toInput),
      page: 1,
      pageSize: 10,
    });
  };

  const handleReset = () => {
    setUserIdInput('');
    setUnmatchedOnly(false);
    setResultInput('');
    setReasonInput('');
    setClientIpInput('');
    setAccountMaskedInput('');
    setFromInput('');
    setToInput('');
    setValidationError('');
    setAppliedQuery({ page: 1, pageSize: 10, unmatchedOnly: false });
  };

  const items = auditsQuery.data?.list ?? [];

  return (
    <div className="space-y-5">
      <div>
        <h1 className="flex items-center gap-2 text-xl font-semibold text-slate-900 dark:text-slate-100">
          <ShieldCheck className="h-5 w-5 text-brand-600 dark:text-brand-400" />
          全站登录审计
        </h1>
        <p className="mt-1 text-xs text-slate-500 dark:text-slate-400">
          检索全站登录、两步验证挑战、限流与撞库探测记录；响应中 IP
          严格脱敏，未传时间窗默认检索近 7 天（服务端默认保留窗口 30 天）。
        </p>
      </div>

      {/* 多维筛选表单 */}
      <form
        onSubmit={handleSubmit}
        className="space-y-4 rounded-xl border border-slate-200 bg-white p-4 dark:border-slate-800 dark:bg-slate-900"
      >
        <div className="flex flex-wrap items-center justify-between gap-3 border-b border-slate-100 pb-3 dark:border-slate-800">
          <label className="inline-flex cursor-pointer items-center gap-2 text-xs font-medium text-rose-700 dark:text-rose-300">
            <input
              type="checkbox"
              checked={unmatchedOnly}
              onChange={(e) => handleUnmatchedToggle(e.target.checked)}
              className="rounded border-slate-300 text-rose-600"
            />
            仅看未命中用户（撞库 / 不存在账号探测样本）
          </label>
          <span className="text-[11px] text-slate-400">
            注：勾选「仅看未命中用户」时与按用户 ID 查询互斥
          </span>
        </div>

        <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
          <div>
            <label className="mb-1 block text-xs text-slate-500">
              结果类型
            </label>
            <select
              aria-label="登录结果"
              value={resultInput}
              onChange={(e) =>
                setResultInput(e.target.value as AdminLoginAuditResult | '')
              }
              className="w-full rounded-lg border border-slate-300 bg-white px-3 py-1.5 text-sm dark:border-slate-700 dark:bg-slate-800"
            >
              {RESULT_OPTIONS.map((opt) => (
                <option key={opt.value || 'ALL'} value={opt.value}>
                  {opt.label}
                </option>
              ))}
            </select>
          </div>

          <div>
            <label className="mb-1 block text-xs text-slate-500">用户 ID</label>
            <input
              type="text"
              disabled={unmatchedOnly}
              value={userIdInput}
              onChange={(e) => setUserIdInput(e.target.value)}
              placeholder={unmatchedOnly ? '未命中模式已禁用' : '精确用户 ID'}
              className="w-full rounded-lg border border-slate-300 bg-white px-3 py-1.5 text-sm disabled:bg-slate-100 disabled:text-slate-400 dark:border-slate-700 dark:bg-slate-800 dark:disabled:bg-slate-800/40"
            />
          </div>

          <div>
            <label className="mb-1 block text-xs text-slate-500">
              客户端 IP（精确反查）
            </label>
            <input
              type="text"
              value={clientIpInput}
              onChange={(e) => setClientIpInput(e.target.value)}
              maxLength={45}
              placeholder="完整 IPv4 / IPv6"
              className="w-full rounded-lg border border-slate-300 bg-white px-3 py-1.5 text-sm dark:border-slate-700 dark:bg-slate-800"
            />
          </div>

          <div>
            <label className="mb-1 block text-xs text-slate-500">
              脱敏账号前缀
            </label>
            <input
              type="text"
              value={accountMaskedInput}
              onChange={(e) => setAccountMaskedInput(e.target.value)}
              maxLength={64}
              placeholder="精确或右前缀匹配"
              className="w-full rounded-lg border border-slate-300 bg-white px-3 py-1.5 text-sm dark:border-slate-700 dark:bg-slate-800"
            />
          </div>

          <div>
            <label className="mb-1 block text-xs text-slate-500">
              原因码（Reason）
            </label>
            <input
              type="text"
              value={reasonInput}
              onChange={(e) => setReasonInput(e.target.value)}
              maxLength={32}
              placeholder="如 BAD_CREDENTIALS"
              className="w-full rounded-lg border border-slate-300 bg-white px-3 py-1.5 text-sm dark:border-slate-700 dark:bg-slate-800"
            />
          </div>

          <div>
            <label className="mb-1 block text-xs text-slate-500">起始时间</label>
            <input
              type="datetime-local"
              value={fromInput}
              onChange={(e) => setFromInput(e.target.value)}
              className="w-full rounded-lg border border-slate-300 bg-white px-3 py-1.5 text-sm dark:border-slate-700 dark:bg-slate-800"
            />
          </div>

          <div>
            <label className="mb-1 block text-xs text-slate-500">截止时间</label>
            <input
              type="datetime-local"
              value={toInput}
              onChange={(e) => setToInput(e.target.value)}
              className="w-full rounded-lg border border-slate-300 bg-white px-3 py-1.5 text-sm dark:border-slate-700 dark:bg-slate-800"
            />
          </div>

          <div className="flex items-end gap-2">
            <button
              type="submit"
              className="inline-flex flex-1 items-center justify-center gap-1 rounded-lg bg-brand-600 px-3 py-1.5 text-sm font-medium text-white hover:bg-brand-700"
            >
              <Search className="h-3.5 w-3.5" />
              检索
            </button>
            <button
              type="button"
              onClick={handleReset}
              className="rounded-lg border border-slate-300 px-3 py-1.5 text-sm text-slate-600 hover:bg-slate-50 dark:border-slate-700 dark:text-slate-300 dark:hover:bg-slate-800"
            >
              重置
            </button>
          </div>
        </div>

        {validationError && (
          <p className="flex items-center gap-1.5 text-xs text-rose-600 dark:text-rose-400">
            <AlertCircle className="h-3.5 w-3.5" />
            {validationError}
          </p>
        )}
      </form>

      {/* 审计表格 */}
      {auditsQuery.isLoading ? (
        <ListSkeleton rows={6} />
      ) : auditsQuery.isError ? (
        <ErrorState
          message={
            auditsQuery.error instanceof Error
              ? auditsQuery.error.message
              : '登录审计加载失败'
          }
          onRetry={() => void auditsQuery.refetch()}
        />
      ) : items.length === 0 ? (
        <EmptyState
          title="当前检索窗口暂无审计记录"
          description="可调整结果筛选、账号或时间范围重试。"
        />
      ) : (
        <div className="overflow-hidden rounded-xl border border-slate-200 bg-white dark:border-slate-800 dark:bg-slate-900">
          <div className="overflow-x-auto">
            <table className="w-full text-left text-xs">
              <thead className="border-b border-slate-200 bg-slate-50 text-slate-500 dark:border-slate-800 dark:bg-slate-800/60 dark:text-slate-400">
                <tr>
                  <th className="px-4 py-3 font-medium">时间</th>
                  <th className="px-4 py-3 font-medium">结果</th>
                  <th className="px-4 py-3 font-medium">命中用户</th>
                  <th className="px-4 py-3 font-medium">脱敏账号</th>
                  <th className="px-4 py-3 font-medium">细分原因</th>
                  <th className="px-4 py-3 font-medium">脱敏 IP</th>
                  <th className="px-4 py-3 font-medium">设备 / UA</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100 dark:divide-slate-800">
                {items.map((row) => {
                  const meta = LOGIN_AUDIT_RESULT_META[row.result];
                  return (
                    <tr
                      key={row.id}
                      className="hover:bg-slate-50/70 dark:hover:bg-slate-800/30"
                    >
                      <td className="px-4 py-3 whitespace-nowrap text-slate-600 dark:text-slate-300">
                        {formatDateTime(row.createdAt)}
                      </td>
                      <td className="px-4 py-3 whitespace-nowrap">
                        <span
                          className={cn(
                            'inline-flex rounded-full px-2 py-0.5 text-[11px] font-medium',
                            meta?.badgeClass ??
                              'bg-slate-100 text-slate-600 dark:bg-slate-800 dark:text-slate-300',
                          )}
                        >
                          {row.resultLabel ?? meta?.label ?? row.result}
                        </span>
                      </td>
                      <td className="px-4 py-3 whitespace-nowrap">
                        {row.userId ? (
                          <Link
                            to={`/users/${row.userId}`}
                            target="_blank"
                            rel="noreferrer"
                            title="查看用户主页"
                            className="font-mono font-medium text-brand-600 hover:underline dark:text-brand-400"
                          >
                            #{row.userId}
                          </Link>
                        ) : (
                          <span className="rounded bg-rose-50 px-1.5 py-0.5 text-[11px] text-rose-700 dark:bg-rose-950/50 dark:text-rose-300">
                            未命中用户
                          </span>
                        )}
                      </td>
                      <td className="px-4 py-3 font-mono text-slate-700 dark:text-slate-300">
                        {row.accountMasked || '--'}
                      </td>
                      <td className="px-4 py-3 text-slate-700 dark:text-slate-300">
                        {row.reasonLabel ?? row.reason ?? '--'}
                      </td>
                      <td className="px-4 py-3 font-mono text-slate-600 dark:text-slate-400">
                        {row.ipMasked || '--'}
                      </td>
                      <td className="max-w-xs px-4 py-3">
                        <p className="font-medium text-slate-700 dark:text-slate-200">
                          {row.deviceLabel || '未知设备'}
                        </p>
                        {row.userAgent && (
                          <p
                            className="truncate text-[11px] text-slate-400"
                            title={row.userAgent}
                          >
                            {row.userAgent}
                          </p>
                        )}
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
        </div>
      )}

      {auditsQuery.data && (
        <Pagination
          page={auditsQuery.data.page}
          pageSize={auditsQuery.data.pageSize}
          total={auditsQuery.data.total}
          onChange={(nextPage) =>
            setAppliedQuery((prev) => ({ ...prev, page: nextPage }))
          }
        />
      )}
    </div>
  );
}
