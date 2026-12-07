import { useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { useMutation, useQuery } from '@tanstack/react-query';
import { AlertCircle, CheckCircle2, Loader2, MailX } from 'lucide-react';
import { confirmUnsubscribe, getUnsubscribeInfo } from '@/api/email';
import type {
  EmailUnsubscribeResponse,
  EmailUnsubscribeScope,
} from '@/types/email';

const FAIL_REASONS: Record<string, string> = {
  USED: '该退订链接已被使用，当前偏好已生效。',
  EXPIRED: '该退订链接已过期，请登录后前往邮件偏好设置进行调整。',
  INVALID: '该退订链接无效，请检查链接是否完整。',
};

/**
 * 公开邮件退订落地页：/unsubscribe?token=...
 * 严格遵循 GET 只读校验、点击 POST 确认原则，防止邮件扫描器误退订。
 */
export function UnsubscribePage() {
  const [searchParams] = useSearchParams();
  const token = searchParams.get('token')?.trim() ?? '';
  const [result, setResult] = useState<EmailUnsubscribeResponse | null>(null);

  const info = useQuery({
    queryKey: ['email-unsubscribe-info', token],
    queryFn: () => getUnsubscribeInfo(token),
    enabled: Boolean(token),
    retry: false,
  });

  const submitMutation = useMutation({
    mutationFn: (scope: EmailUnsubscribeScope) =>
      confirmUnsubscribe(token, scope),
    onSuccess: (res) => {
      setResult(res);
    },
  });

  if (!token) {
    return (
      <div className="mx-auto max-w-md px-4 py-16">
        <div className="rounded-xl border border-rose-200 bg-rose-50 p-6 text-center dark:border-rose-900/50 dark:bg-rose-950/30">
          <AlertCircle className="mx-auto h-8 w-8 text-rose-600 dark:text-rose-400" />
          <h1 className="mt-3 text-base font-semibold text-slate-900 dark:text-slate-100">
            退订链接无效
          </h1>
          <p className="mt-2 text-sm text-slate-600 dark:text-slate-300">
            缺少退订令牌，请从邮件中的完整退订链接进入。
          </p>
          <Link
            to="/settings/email"
            className="mt-5 inline-block rounded-lg bg-brand-600 px-4 py-2 text-sm font-medium text-white hover:bg-brand-700"
          >
            前往邮件偏好设置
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
    if (result.unsubscribed) {
      return (
        <div className="mx-auto max-w-md px-4 py-16">
          <div className="rounded-xl border border-emerald-200 bg-white p-6 text-center dark:border-emerald-900/50 dark:bg-slate-900">
            <CheckCircle2 className="mx-auto h-10 w-10 text-emerald-600 dark:text-emerald-400" />
            <h1 className="mt-3 text-lg font-semibold text-slate-900 dark:text-slate-100">
              退订成功
            </h1>
            <p className="mt-2 text-sm text-slate-600 dark:text-slate-300">
              {result.scope === 'ALL'
                ? '已为你关闭全部非安全类社区通知邮件。'
                : `已为你退订【${info.data?.categoryLabel ?? result.category ?? '该类别'}】邮件。`}
            </p>
            <Link
              to="/settings/email"
              className="mt-5 inline-block rounded-lg bg-brand-600 px-4 py-2 text-sm font-medium text-white hover:bg-brand-700"
            >
              前往邮件偏好设置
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
            未能完成退订
          </h1>
          <p className="mt-2 text-sm text-slate-600 dark:text-slate-300">
            {FAIL_REASONS[reason] ?? '退订链接无效或已过期。'}
          </p>
          <Link
            to="/settings/email"
            className="mt-5 inline-block rounded-lg bg-brand-600 px-4 py-2 text-sm font-medium text-white hover:bg-brand-700"
          >
            前往邮件偏好设置
          </Link>
        </div>
      </div>
    );
  }

  // alreadyUsed=true 时后端 Converter 会把 valid 设为 false，需优先识别
  if (info.data?.alreadyUsed) {
    return (
      <div className="mx-auto max-w-md px-4 py-16">
        <div className="rounded-xl border border-slate-200 bg-white p-6 text-center dark:border-slate-800 dark:bg-slate-900">
          <CheckCircle2 className="mx-auto h-9 w-9 text-brand-600 dark:text-brand-400" />
          <h1 className="mt-3 text-base font-semibold text-slate-900 dark:text-slate-100">
            该链接已完成过退订
          </h1>
          <p className="mt-2 text-sm text-slate-600 dark:text-slate-300">
            邮箱 {info.data.emailMasked || '当前账号'} 的【
            {info.data.categoryLabel ?? info.data.category ?? '该类别'}
            】退订操作此前已生效。如需调整订阅开关，请进入邮件偏好设置。
          </p>
          <Link
            to="/settings/email"
            className="mt-5 inline-block rounded-lg bg-brand-600 px-4 py-2 text-sm font-medium text-white hover:bg-brand-700"
          >
            前往邮件偏好设置
          </Link>
        </div>
      </div>
    );
  }

  if (info.isError || !info.data?.valid) {
    return (
      <div className="mx-auto max-w-md px-4 py-16">
        <div className="rounded-xl border border-rose-200 bg-rose-50 p-6 text-center dark:border-rose-900/50 dark:bg-rose-950/30">
          <AlertCircle className="mx-auto h-8 w-8 text-rose-600 dark:text-rose-400" />
          <h1 className="mt-3 text-base font-semibold text-slate-900 dark:text-slate-100">
            链接无效或已过期
          </h1>
          <p className="mt-2 text-sm text-slate-600 dark:text-slate-300">
            该退订链接已失效。你可以登录后前往邮件偏好设置管理各类通知。
          </p>
          <Link
            to="/settings/email"
            className="mt-5 inline-block rounded-lg bg-brand-600 px-4 py-2 text-sm font-medium text-white hover:bg-brand-700"
          >
            前往邮件偏好设置
          </Link>
        </div>
      </div>
    );
  }

  const categoryLabel = info.data.categoryLabel ?? info.data.category ?? '此类';

  return (
    <div className="mx-auto max-w-md px-4 py-16">
      <div className="rounded-xl border border-slate-200 bg-white p-6 dark:border-slate-800 dark:bg-slate-900">
        <div className="flex items-center gap-2 text-brand-600 dark:text-brand-400">
          <MailX className="h-5 w-5" />
          <h1 className="text-lg font-semibold text-slate-900 dark:text-slate-100">
            退订邮件通知
          </h1>
        </div>

        <p className="mt-3 text-sm leading-relaxed text-slate-600 dark:text-slate-300">
          即将为邮箱{' '}
          <strong className="font-mono text-slate-900 dark:text-slate-100">
            {info.data.emailMasked || '当前用户'}
          </strong>{' '}
          调整通知订阅。你可以仅退订当前类别，或一次性关闭全部非安全类通知邮件。
        </p>

        <div className="mt-3 rounded-lg bg-slate-50 px-4 py-2.5 text-sm text-slate-700 dark:bg-slate-800 dark:text-slate-200">
          当前邮件类别：<strong>{categoryLabel}</strong>
        </div>

        <div className="mt-5 space-y-2.5">
          <button
            type="button"
            onClick={() => submitMutation.mutate('CATEGORY')}
            disabled={submitMutation.isPending}
            className="w-full rounded-lg bg-brand-600 px-4 py-2.5 text-sm font-medium text-white transition hover:bg-brand-700 disabled:opacity-50"
          >
            仅退订【{categoryLabel}】邮件
          </button>

          <button
            type="button"
            onClick={() => submitMutation.mutate('ALL')}
            disabled={submitMutation.isPending}
            className="w-full rounded-lg border border-slate-300 px-4 py-2.5 text-sm font-medium text-slate-700 transition hover:bg-slate-50 disabled:opacity-50 dark:border-slate-600 dark:text-slate-200 dark:hover:bg-slate-800"
          >
            退订全部非安全类邮件
          </button>
        </div>

        <p className="mt-4 text-center text-xs text-slate-400">
          账号安全与处罚/审核类邮件为保障账号安全不会退订。
        </p>
      </div>
    </div>
  );
}
