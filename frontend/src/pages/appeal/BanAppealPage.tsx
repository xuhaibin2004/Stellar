import { useState } from 'react';
import { Link } from 'react-router-dom';
import { useMutation } from '@tanstack/react-query';
import {
  CheckCircle2,
  Plus,
  RefreshCw,
  ShieldAlert,
  Trash2,
} from 'lucide-react';
import { createBanAppeal, getBanAppealStatus } from '@/api/appeal';
import type { AppealItem } from '@/types/appeal';
import { formatDateTime } from '@/utils/format';
import {
  APPEAL_STATUS_META,
  RESTORATION_STATUS_LABELS,
  validateSiteRelativeEvidenceUrl,
} from '@/utils/governanceLabels';
import { cn } from '@/utils/cn';
import { toast } from 'sonner';

type BanTab = 'submit' | 'status';

const MAX_EVIDENCE = 5;

/**
 * 公开免登录封禁申诉页：/appeals/ban
 * 供被封禁用户通过账号+密码校验身份后提交申诉与查询近期封禁申诉进度。
 */
export function BanAppealPage() {
  const [tab, setTab] = useState<BanTab>('submit');

  // 两个 Tab 共用凭证输入，提交后可无缝切到查进度
  const [account, setAccount] = useState('');
  const [password, setPassword] = useState('');
  const [reason, setReason] = useState('');
  const [evidenceInput, setEvidenceInput] = useState('');
  const [evidenceUrls, setEvidenceUrls] = useState<string[]>([]);

  const [createdId, setCreatedId] = useState<string | null>(null);
  const [statusList, setStatusList] = useState<AppealItem[] | null>(null);

  const submitMutation = useMutation({
    mutationFn: () =>
      createBanAppeal({
        account: account.trim(),
        password,
        reason: reason.trim(),
        evidenceUrls: evidenceUrls.length > 0 ? evidenceUrls : undefined,
      }),
    onSuccess: (created) => {
      setCreatedId(created.id);
      setReason('');
      setEvidenceUrls([]);
      toast.success('封禁申诉已提交，请等待管理员审理');
    },
  });

  const statusMutation = useMutation({
    mutationFn: () =>
      getBanAppealStatus({
        account: account.trim(),
        password,
      }),
    onSuccess: (list) => {
      setStatusList(list);
    },
  });

  const handleAddEvidence = () => {
    if (evidenceUrls.length >= MAX_EVIDENCE) {
      toast.error(`最多添加 ${MAX_EVIDENCE} 条举证路径`);
      return;
    }
    const err = validateSiteRelativeEvidenceUrl(evidenceInput);
    if (err) {
      toast.error(err);
      return;
    }
    const trimmed = evidenceInput.trim();
    if (evidenceUrls.includes(trimmed)) {
      toast.info('该路径已添加');
      return;
    }
    setEvidenceUrls((prev) => [...prev, trimmed]);
    setEvidenceInput('');
  };

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    if (!account.trim() || !password) {
      toast.error('请输入被封禁账号与密码');
      return;
    }
    if (reason.trim().length < 10) {
      toast.error('申诉理由至少填写 10 个字');
      return;
    }
    submitMutation.mutate();
  };

  const handleQueryStatus = (e: React.FormEvent) => {
    e.preventDefault();
    if (!account.trim() || !password) {
      toast.error('请输入账号与密码以核验身份');
      return;
    }
    statusMutation.mutate();
  };

  return (
    <div className="mx-auto max-w-xl px-4 py-10">
      <div className="mb-6 flex items-start gap-3">
        <ShieldAlert className="mt-0.5 h-6 w-6 shrink-0 text-rose-600 dark:text-rose-400" />
        <div>
          <h1 className="text-xl font-semibold text-slate-900 dark:text-slate-100">
            账号封禁申诉中心
          </h1>
          <p className="mt-1 text-sm text-slate-500 dark:text-slate-400">
            仅限处于封禁状态的账号通过账号密码验证身份后提交申诉与查询进度（仅管理员可解封）。
          </p>
        </div>
      </div>

      <div
        role="tablist"
        aria-label="封禁申诉功能"
        className="mb-5 flex gap-1 rounded-xl border border-slate-200 bg-white p-1 dark:border-slate-800 dark:bg-slate-900"
      >
        {(
          [
            { value: 'submit', label: '提交封禁申诉' },
            { value: 'status', label: '查询申诉进度' },
          ] as const
        ).map((item) => (
          <button
            key={item.value}
            type="button"
            role="tab"
            aria-selected={tab === item.value}
            onClick={() => setTab(item.value)}
            className={cn(
              'flex-1 rounded-lg px-4 py-2 text-sm font-medium transition',
              tab === item.value
                ? 'bg-brand-600 text-white'
                : 'text-slate-600 hover:bg-slate-100 dark:text-slate-300 dark:hover:bg-slate-800',
            )}
          >
            {item.label}
          </button>
        ))}
      </div>

      {tab === 'submit' ? (
        <div className="rounded-xl border border-slate-200 bg-white p-6 dark:border-slate-800 dark:bg-slate-900">
          {createdId && (
            <div className="mb-5 flex items-start gap-2.5 rounded-lg border border-emerald-200 bg-emerald-50 p-3.5 text-sm text-emerald-800 dark:border-emerald-900/50 dark:bg-emerald-950/30 dark:text-emerald-200">
              <CheckCircle2 className="mt-0.5 h-5 w-5 shrink-0" />
              <div>
                <p className="font-medium">
                  申诉提交成功（工单号 #{createdId}）
                </p>
                <button
                  type="button"
                  onClick={() => {
                    setTab('status');
                    statusMutation.mutate();
                  }}
                  className="mt-1 text-xs font-medium underline"
                >
                  立即查询申诉进度 →
                </button>
              </div>
            </div>
          )}

          <form onSubmit={handleSubmit} className="space-y-4" noValidate>
            <div>
              <label
                htmlFor="ban-account"
                className="block text-sm font-medium text-slate-700 dark:text-slate-200"
              >
                账号
              </label>
              <input
                id="ban-account"
                type="text"
                value={account}
                onChange={(e) => setAccount(e.target.value)}
                placeholder="用户名或绑定邮箱"
                className="mt-1.5 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm outline-none focus:border-brand-500 dark:border-slate-600 dark:bg-slate-800"
              />
            </div>

            <div>
              <label
                htmlFor="ban-password"
                className="block text-sm font-medium text-slate-700 dark:text-slate-200"
              >
                密码
              </label>
              <input
                id="ban-password"
                type="password"
                value={password}
                onChange={(e) => setPassword(e.target.value)}
                placeholder="请输入账号密码"
                className="mt-1.5 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm outline-none focus:border-brand-500 dark:border-slate-600 dark:bg-slate-800"
              />
            </div>

            <div>
              <div className="flex items-center justify-between text-sm text-slate-700 dark:text-slate-200">
                <label htmlFor="ban-reason" className="font-medium">
                  申诉理由（10–1000 字）
                </label>
                <span className="text-xs text-slate-400">
                  {reason.length} / 1000
                </span>
              </div>
              <textarea
                id="ban-reason"
                rows={4}
                maxLength={1000}
                value={reason}
                onChange={(e) => setReason(e.target.value)}
                placeholder="请客观陈述情况及申诉原因，至少 10 个字符…"
                className="mt-1.5 w-full resize-none rounded-lg border border-slate-300 px-3 py-2 text-sm outline-none focus:border-brand-500 dark:border-slate-600 dark:bg-slate-800"
              />
            </div>

            <div>
              <label
                htmlFor="ban-evidence"
                className="block text-xs font-medium text-slate-600 dark:text-slate-300"
              >
                举证路径（可选，仅支持以 / 开头的站内相对路径，最多 {MAX_EVIDENCE} 条）
              </label>
              <div className="mt-1.5 flex gap-2">
                <input
                  id="ban-evidence"
                  type="text"
                  value={evidenceInput}
                  onChange={(e) => setEvidenceInput(e.target.value)}
                  placeholder="/uploads/2026/03/example.png"
                  className="flex-1 rounded-lg border border-slate-300 px-3 py-2 font-mono text-xs outline-none focus:border-brand-500 dark:border-slate-600 dark:bg-slate-800"
                />
                <button
                  type="button"
                  onClick={handleAddEvidence}
                  disabled={!evidenceInput.trim()}
                  className="inline-flex items-center gap-1 rounded-lg border border-slate-300 px-3 py-2 text-xs font-medium text-slate-700 hover:bg-slate-50 disabled:opacity-50 dark:border-slate-600 dark:text-slate-200 dark:hover:bg-slate-800"
                >
                  <Plus className="h-3.5 w-3.5" />
                  添加
                </button>
              </div>
              {evidenceUrls.length > 0 && (
                <ul className="mt-2 space-y-1">
                  {evidenceUrls.map((url) => (
                    <li
                      key={url}
                      className="flex items-center justify-between rounded bg-slate-50 px-2.5 py-1 font-mono text-xs text-slate-700 dark:bg-slate-800 dark:text-slate-200"
                    >
                      <span className="truncate">{url}</span>
                      <button
                        type="button"
                        onClick={() =>
                          setEvidenceUrls((prev) => prev.filter((u) => u !== url))
                        }
                        aria-label={`删除 ${url}`}
                        className="ml-2 text-slate-400 hover:text-rose-600"
                      >
                        <Trash2 className="h-3.5 w-3.5" />
                      </button>
                    </li>
                  ))}
                </ul>
              )}
            </div>

            <button
              type="submit"
              disabled={submitMutation.isPending}
              className="w-full rounded-lg bg-brand-600 px-4 py-2.5 text-sm font-medium text-white hover:bg-brand-700 disabled:opacity-50"
            >
              {submitMutation.isPending ? '提交中…' : '提交封禁申诉'}
            </button>
          </form>
        </div>
      ) : (
        <div className="space-y-5">
          <form
            onSubmit={handleQueryStatus}
            className="rounded-xl border border-slate-200 bg-white p-6 dark:border-slate-800 dark:bg-slate-900"
            noValidate
          >
            <div className="grid gap-3 sm:grid-cols-2">
              <div>
                <label
                  htmlFor="ban-status-account"
                  className="block text-xs font-medium text-slate-700 dark:text-slate-200"
                >
                  账号
                </label>
                <input
                  id="ban-status-account"
                  type="text"
                  value={account}
                  onChange={(e) => setAccount(e.target.value)}
                  placeholder="用户名或绑定邮箱"
                  className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm outline-none focus:border-brand-500 dark:border-slate-600 dark:bg-slate-800"
                />
              </div>

              <div>
                <label
                  htmlFor="ban-status-password"
                  className="block text-xs font-medium text-slate-700 dark:text-slate-200"
                >
                  密码
                </label>
                <input
                  id="ban-status-password"
                  type="password"
                  value={password}
                  onChange={(e) => setPassword(e.target.value)}
                  placeholder="请输入账号密码"
                  className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm outline-none focus:border-brand-500 dark:border-slate-600 dark:bg-slate-800"
                />
              </div>
            </div>

            <div className="mt-4 flex flex-wrap items-center justify-between gap-2">
              <span className="text-xs text-slate-400">
                仅展示最近 5 条封禁申诉；请手动刷新，勿频繁请求以免触发安全限流。
              </span>
              <button
                type="submit"
                disabled={statusMutation.isPending}
                className="inline-flex items-center gap-1.5 rounded-lg bg-brand-600 px-4 py-2 text-sm font-medium text-white hover:bg-brand-700 disabled:opacity-50"
              >
                <RefreshCw
                  className={cn(
                    'h-4 w-4',
                    statusMutation.isPending && 'animate-spin',
                  )}
                />
                {statusMutation.isPending ? '查询中…' : '查询申诉进度'}
              </button>
            </div>
          </form>

          {statusList !== null && (
            <div className="space-y-3">
              {statusList.length === 0 ? (
                <div className="rounded-xl border border-slate-200 bg-white p-6 text-center text-sm text-slate-500 dark:border-slate-800 dark:bg-slate-900 dark:text-slate-400">
                  暂无封禁申诉记录
                </div>
              ) : (
                statusList.map((item) => {
                  const meta = APPEAL_STATUS_META[item.status] ?? {
                    label: item.status,
                    badgeClass:
                      'bg-slate-100 text-slate-600 dark:bg-slate-800 dark:text-slate-300',
                  };
                  return (
                    <div
                      key={item.id}
                      className="rounded-xl border border-slate-200 bg-white p-5 dark:border-slate-800 dark:bg-slate-900"
                    >
                      <div className="flex items-center justify-between gap-2">
                        <span className="text-sm font-medium text-slate-900 dark:text-slate-100">
                          封禁申诉 #{item.id}
                        </span>
                        <span
                          className={cn(
                            'rounded-full px-2.5 py-0.5 text-xs font-medium',
                            meta.badgeClass,
                          )}
                        >
                          {meta.label}
                        </span>
                      </div>

                      <p className="mt-2 text-xs text-slate-600 dark:text-slate-300">
                        申诉理由：{item.reason}
                      </p>

                      {item.handleNote && (
                        <div className="mt-2 rounded-lg bg-slate-50 px-3 py-2 text-xs text-slate-600 dark:bg-slate-800/70 dark:text-slate-300">
                          审理结论：{item.handleNote}
                          {item.restorationStatus &&
                            item.restorationStatus !== 'NONE' && (
                              <span className="ml-2 text-slate-500">
                                （
                                {RESTORATION_STATUS_LABELS[
                                  item.restorationStatus
                                ] ?? item.restorationStatus}
                                ）
                              </span>
                            )}
                        </div>
                      )}

                      <div className="mt-3 flex flex-wrap gap-x-4 text-xs text-slate-400">
                        <span>提交于 {formatDateTime(item.createdAt)}</span>
                        {item.handledAt && (
                          <span>处理于 {formatDateTime(item.handledAt)}</span>
                        )}
                      </div>
                    </div>
                  );
                })
              )}
            </div>
          )}
        </div>
      )}

      <p className="mt-6 text-center text-sm text-slate-500 dark:text-slate-400">
        已解封或记得正常账号？
        <Link
          to="/login"
          className="ml-1 font-medium text-brand-600 hover:underline dark:text-brand-400"
        >
          返回登录
        </Link>
      </p>
    </div>
  );
}
