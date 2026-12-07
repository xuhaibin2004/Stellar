import { useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { AlertCircle, AlertTriangle, CheckCircle2, Loader2 } from 'lucide-react';
import { confirmAccountDeletion, getDeletionConfirmInfo } from '@/api/account';
import { useAuthStore } from '@/stores/authStore';
import { useRealtimeStore } from '@/stores/realtimeStore';
import type { AccountDeletionConfirmResponse } from '@/types/account';
import { formatDateTime } from '@/utils/format';

const REASON_LABELS: Record<string, string> = {
  NOT_FOUND: '注销确认链接不存在或参数无效，请从邮件完整链接进入。',
  USED: '该注销确认链接已被使用。',
  EXPIRED: '该注销确认链接已过期，如仍需注销请重新发起申请。',
  INVALID: '该注销确认链接无效或账号状态已变化。',
};

/**
 * 公开账号注销最终确认落地页：/account/delete-confirm?token=...
 * 仅展示只读确认信息，必须由用户勾选不可逆警告并手动点击按钮后才消费令牌执行注销。
 */
export function AccountDeleteConfirmPage() {
  const [searchParams] = useSearchParams();
  const queryClient = useQueryClient();
  const token = searchParams.get('token')?.trim() ?? '';
  const [acknowledged, setAcknowledged] = useState(false);
  const [result, setResult] = useState<AccountDeletionConfirmResponse | null>(
    null,
  );

  const info = useQuery({
    queryKey: ['account-deletion-confirm-info', token],
    queryFn: () => getDeletionConfirmInfo(token),
    enabled: Boolean(token),
    retry: false,
  });

  const confirmMutation = useMutation({
    mutationFn: () => confirmAccountDeletion(token),
    onSuccess: (res) => {
      setResult(res);
      if (res.deleted) {
        useAuthStore.getState().clear();
        useRealtimeStore.getState().reset();
        queryClient.clear();
      }
    },
  });

  if (!token) {
    return (
      <div className="mx-auto max-w-md px-4 py-16">
        <div className="rounded-xl border border-rose-200 bg-rose-50 p-6 text-center dark:border-rose-900/50 dark:bg-rose-950/30">
          <AlertCircle className="mx-auto h-8 w-8 text-rose-600 dark:text-rose-400" />
          <h1 className="mt-3 text-base font-semibold text-slate-900 dark:text-slate-100">
            链接无效
          </h1>
          <p className="mt-2 text-sm text-slate-600 dark:text-slate-300">
            缺少注销确认令牌，请从邮件中的完整链接访问。
          </p>
          <Link
            to="/"
            className="mt-5 inline-block rounded-lg bg-brand-600 px-4 py-2 text-sm font-medium text-white hover:bg-brand-700"
          >
            返回首页
          </Link>
        </div>
      </div>
    );
  }

  if (info.isLoading) {
    return (
      <div className="flex items-center justify-center py-24">
        <Loader2 className="h-7 w-7 animate-spin text-brand-600" />
      </div>
    );
  }

  if (result) {
    if (result.deleted) {
      return (
        <div className="mx-auto max-w-md px-4 py-16">
          <div className="rounded-xl border border-slate-200 bg-white p-6 text-center dark:border-slate-800 dark:bg-slate-900">
            <CheckCircle2 className="mx-auto h-10 w-10 text-emerald-600 dark:text-emerald-400" />
            <h1 className="mt-3 text-lg font-semibold text-slate-900 dark:text-slate-100">
              账号已永久注销
            </h1>
            <p className="mt-2 text-sm text-slate-600 dark:text-slate-300">
              你的账号已完成匿名化与清理，感谢曾经在繁星阁的相伴。
            </p>
            <Link
              to="/"
              className="mt-5 inline-block rounded-lg bg-brand-600 px-4 py-2 text-sm font-medium text-white hover:bg-brand-700"
            >
              返回首页
            </Link>
          </div>
        </div>
      );
    }

    const reason = result.reason ?? 'INVALID';
    return (
      <div className="mx-auto max-w-md px-4 py-16">
        <div className="rounded-xl border border-rose-200 bg-rose-50 p-6 text-center dark:border-rose-900/50 dark:bg-rose-950/30">
          <AlertCircle className="mx-auto h-8 w-8 text-rose-600 dark:text-rose-400" />
          <h1 className="mt-3 text-base font-semibold text-slate-900 dark:text-slate-100">
            无法完成注销确认
          </h1>
          <p className="mt-2 text-sm text-slate-600 dark:text-slate-300">
            {REASON_LABELS[reason] ?? '注销确认链接无效或已失效。'}
          </p>
          <Link
            to="/"
            className="mt-5 inline-block rounded-lg bg-brand-600 px-4 py-2 text-sm font-medium text-white hover:bg-brand-700"
          >
            返回首页
          </Link>
        </div>
      </div>
    );
  }

  if (info.isError || !info.data?.valid) {
    const reason = info.data?.reason ?? 'INVALID';
    return (
      <div className="mx-auto max-w-md px-4 py-16">
        <div className="rounded-xl border border-rose-200 bg-rose-50 p-6 text-center dark:border-rose-900/50 dark:bg-rose-950/30">
          <AlertCircle className="mx-auto h-8 w-8 text-rose-600 dark:text-rose-400" />
          <h1 className="mt-3 text-base font-semibold text-slate-900 dark:text-slate-100">
            注销链接已失效
          </h1>
          <p className="mt-2 text-sm text-slate-600 dark:text-slate-300">
            {REASON_LABELS[reason] ?? '该注销确认链接无效或已过期。'}
          </p>
          <Link
            to="/"
            className="mt-5 inline-block rounded-lg bg-brand-600 px-4 py-2 text-sm font-medium text-white hover:bg-brand-700"
          >
            返回首页
          </Link>
        </div>
      </div>
    );
  }

  return (
    <div className="mx-auto max-w-md px-4 py-16">
      <div className="rounded-xl border border-rose-200 bg-white p-6 shadow-sm dark:border-rose-900/50 dark:bg-slate-900">
        <div className="flex items-center gap-2 text-rose-600 dark:text-rose-400">
          <AlertTriangle className="h-5 w-5" />
          <h1 className="text-lg font-semibold text-slate-900 dark:text-slate-100">
            最终确认永久注销账号
          </h1>
        </div>

        <div className="mt-4 rounded-lg bg-slate-50 px-4 py-3 text-sm dark:bg-slate-800">
          <div>
            待注销账号：<strong>{info.data.nicknameMasked ?? '—'}</strong>
          </div>
          {info.data.expiresAt && (
            <div className="mt-1 text-xs text-slate-500 dark:text-slate-400">
              链接有效期至 {formatDateTime(info.data.expiresAt)}
            </div>
          )}
        </div>

        <div className="mt-4 rounded-lg border border-rose-200 bg-rose-50 p-3.5 text-xs leading-relaxed text-rose-800 dark:border-rose-900/50 dark:bg-rose-950/30 dark:text-rose-300">
          <p className="font-semibold">风险警示：此操作不可逆！</p>
          <p className="mt-1">
            确认后你的账号将被立即冻结并清理、个人资料匿名化、所有登录设备与凭证永久作废，且无法恢复。
          </p>
        </div>

        <label className="mt-4 flex cursor-pointer items-start gap-2 text-sm text-slate-700 dark:text-slate-200">
          <input
            type="checkbox"
            checked={acknowledged}
            onChange={(e) => setAcknowledged(e.target.checked)}
            className="mt-0.5 h-4 w-4 rounded border-slate-300 text-rose-600 focus:ring-rose-500"
          />
          <span>我已知晓账号注销不可逆，且已自行备份重要数据</span>
        </label>

        <button
          type="button"
          onClick={() => confirmMutation.mutate()}
          disabled={!acknowledged || confirmMutation.isPending}
          className="mt-5 w-full rounded-lg bg-rose-600 px-4 py-2.5 text-sm font-medium text-white transition hover:bg-rose-700 disabled:cursor-not-allowed disabled:opacity-40"
        >
          {confirmMutation.isPending ? '正在注销…' : '确认永久注销'}
        </button>
      </div>
    </div>
  );
}
