import { useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { AlertCircle, CheckCircle2, Loader2, MailCheck } from 'lucide-react';
import { confirmEmail, getEmailConfirmInfo } from '@/api/account';
import { useAuthStore } from '@/stores/authStore';
import type { EmailConfirmResponse } from '@/types/account';
import { formatDateTime } from '@/utils/format';

const REASON_LABELS: Record<string, string> = {
  NOT_FOUND: '确认链接不存在或参数有误，请从邮件完整链接重新进入。',
  USED: '该确认链接已被使用，无需重复确认。',
  EXPIRED: '该确认链接已过期，请前往账号安全页重新发送确认邮件。',
  INVALID: '该确认链接已失效，请前往账号安全页重新发起。',
};

/**
 * 公开邮箱验证 / 换绑确认落地页：/account/confirm?token=...
 * 必须由用户显式点击按钮才触发 POST 确认，防止邮件安全扫描器预抓取误消费令牌。
 */
export function EmailConfirmPage() {
  const [searchParams] = useSearchParams();
  const queryClient = useQueryClient();
  const isLoggedIn = Boolean(useAuthStore((state) => state.accessToken));
  const token = searchParams.get('token')?.trim() ?? '';
  const [confirmed, setConfirmed] = useState<EmailConfirmResponse | null>(null);

  const info = useQuery({
    queryKey: ['email-confirm-info', token],
    queryFn: () => getEmailConfirmInfo(token),
    enabled: Boolean(token),
    retry: false,
  });

  const confirmMutation = useMutation({
    mutationFn: () => confirmEmail(token),
    onSuccess: (res) => {
      setConfirmed(res);
      void queryClient.invalidateQueries({ queryKey: ['account-security'] });
    },
  });

  if (!token) {
    return (
      <div className="mx-auto max-w-md px-4 py-16">
        <div className="rounded-xl border border-rose-200 bg-rose-50 p-6 text-center dark:border-rose-900/50 dark:bg-rose-950/30">
          <AlertCircle className="mx-auto h-8 w-8 text-rose-600 dark:text-rose-400" />
          <h1 className="mt-3 text-base font-semibold text-slate-900 dark:text-slate-100">
            确认链接无效
          </h1>
          <p className="mt-2 text-sm text-slate-600 dark:text-slate-300">
            缺少确认令牌，请从邮件中的完整链接进入。
          </p>
          <Link
            to={isLoggedIn ? '/settings/account' : '/login'}
            className="mt-5 inline-block rounded-lg bg-brand-600 px-4 py-2 text-sm font-medium text-white hover:bg-brand-700"
          >
            {isLoggedIn ? '返回账号安全设置' : '前往登录'}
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

  if (confirmed) {
    return (
      <div className="mx-auto max-w-md px-4 py-16">
        <div className="rounded-xl border border-emerald-200 bg-white p-6 text-center dark:border-emerald-900/50 dark:bg-slate-900">
          <CheckCircle2 className="mx-auto h-10 w-10 text-emerald-600 dark:text-emerald-400" />
          <h1 className="mt-3 text-lg font-semibold text-slate-900 dark:text-slate-100">
            {confirmed.changed ? '新邮箱换绑成功' : '邮箱验证成功'}
          </h1>
          <p className="mt-2 text-sm text-slate-600 dark:text-slate-300">
            生效邮箱：<strong className="font-mono">{confirmed.email}</strong>
          </p>
          <Link
            to={isLoggedIn ? '/settings/account' : '/login'}
            className="mt-5 inline-block rounded-lg bg-brand-600 px-4 py-2 text-sm font-medium text-white hover:bg-brand-700"
          >
            {isLoggedIn ? '返回账号安全设置' : '前往登录'}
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
            链接已失效
          </h1>
          <p className="mt-2 text-sm text-slate-600 dark:text-slate-300">
            {REASON_LABELS[reason] ?? '该邮箱确认链接无效或已过期。'}
          </p>
          <Link
            to={isLoggedIn ? '/settings/account' : '/login'}
            className="mt-5 inline-block rounded-lg bg-brand-600 px-4 py-2 text-sm font-medium text-white hover:bg-brand-700"
          >
            {isLoggedIn ? '前往账号安全设置' : '前往登录'}
          </Link>
        </div>
      </div>
    );
  }

  const isChange = info.data.purpose === 'CHANGE_EMAIL';

  return (
    <div className="mx-auto max-w-md px-4 py-16">
      <div className="rounded-xl border border-slate-200 bg-white p-6 dark:border-slate-800 dark:bg-slate-900">
        <div className="flex items-center gap-2 text-brand-600 dark:text-brand-400">
          <MailCheck className="h-5 w-5" />
          <h1 className="text-lg font-semibold text-slate-900 dark:text-slate-100">
            {isChange ? '确认换绑新邮箱' : '确认验证邮箱'}
          </h1>
        </div>

        <p className="mt-3 text-sm leading-relaxed text-slate-600 dark:text-slate-300">
          {isChange
            ? '请确认将当前账号的绑定邮箱变更为以下新邮箱：'
            : '请确认验证以下邮箱为当前账号的有效邮箱：'}
        </p>

        <div className="mt-3 rounded-lg bg-slate-50 px-4 py-3 text-center dark:bg-slate-800">
          <div className="font-mono text-base font-semibold text-slate-900 dark:text-slate-100">
            {info.data.email ?? '—'}
          </div>
          {info.data.expiresAt && (
            <div className="mt-1 text-xs text-slate-400">
              链接有效期至 {formatDateTime(info.data.expiresAt)}
            </div>
          )}
        </div>

        <button
          type="button"
          onClick={() => confirmMutation.mutate()}
          disabled={confirmMutation.isPending}
          className="mt-5 w-full rounded-lg bg-brand-600 px-4 py-2.5 text-sm font-medium text-white transition hover:bg-brand-700 disabled:opacity-50"
        >
          {confirmMutation.isPending
            ? '确认中…'
            : isChange
              ? '确认换绑新邮箱'
              : '确认验证邮箱'}
        </button>
      </div>
    </div>
  );
}
