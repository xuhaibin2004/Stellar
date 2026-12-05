import { useState } from 'react';
import { Link, useNavigate, useSearchParams } from 'react-router-dom';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { useMutation, useQuery } from '@tanstack/react-query';
import { AlertCircle, Loader2 } from 'lucide-react';
import { resetPassword, validateResetToken } from '@/api/auth';
import { cn } from '@/utils/cn';
import { toast } from 'sonner';

const schema = z
  .object({
    newPassword: z
      .string()
      .min(8, '密码至少 8 位')
      .max(32, '密码最多 32 位')
      .regex(/^(?=.*[A-Za-z])(?=.*\d).+$/, '密码必须同时包含字母与数字'),
    confirmPassword: z.string().min(1, '请再次输入密码'),
  })
  .refine((values) => values.newPassword === values.confirmPassword, {
    message: '两次输入的密码不一致',
    path: ['confirmPassword'],
  });

type FormValues = z.infer<typeof schema>;

/** 重置密码落地页：/reset-password?token=... */
export function ResetPasswordPage() {
  const [searchParams] = useSearchParams();
  const navigate = useNavigate();
  const token = searchParams.get('token') ?? '';
  const [done, setDone] = useState(false);

  const { data, isLoading, isError } = useQuery({
    queryKey: ['reset-token', token],
    queryFn: () => validateResetToken(token),
    enabled: Boolean(token),
    retry: false,
  });

  const form = useForm<FormValues>({
    resolver: zodResolver(schema),
    defaultValues: { newPassword: '', confirmPassword: '' },
  });

  const mutation = useMutation({
    mutationFn: (values: FormValues) => resetPassword(token, values.newPassword),
    onSuccess: () => {
      setDone(true);
      toast.success('密码重置成功，请登录');
      window.setTimeout(() => navigate('/login', { replace: true }), 1500);
    },
    onError: (error: Error) => toast.error(error.message || '重置失败'),
  });

  // 令牌缺失
  if (!token) {
    return (
      <div className="mx-auto max-w-md px-4 py-16">
        <div className="rounded-xl border border-rose-200 bg-rose-50 p-6 text-center dark:border-rose-900/50 dark:bg-rose-950/30">
          <AlertCircle className="mx-auto h-8 w-8 text-rose-600 dark:text-rose-400" />
          <h1 className="mt-3 text-base font-semibold text-slate-900 dark:text-slate-100">
            链接无效
          </h1>
          <p className="mt-2 text-sm text-slate-600 dark:text-slate-300">
            缺少重置令牌，请从邮件中的完整链接进入。
          </p>
          <Link
            to="/forgot-password"
            className="mt-4 inline-block rounded-lg bg-brand-600 px-4 py-2 text-sm font-medium text-white hover:bg-brand-700"
          >
            重新申请重置
          </Link>
        </div>
      </div>
    );
  }

  if (isLoading) {
    return (
      <div className="flex items-center justify-center py-24">
        <Loader2 className="h-6 w-6 animate-spin text-slate-400" />
      </div>
    );
  }

  // 令牌无效 / 过期
  if (isError || !data?.valid) {
    return (
      <div className="mx-auto max-w-md px-4 py-16">
        <div className="rounded-xl border border-rose-200 bg-rose-50 p-6 text-center dark:border-rose-900/50 dark:bg-rose-950/30">
          <AlertCircle className="mx-auto h-8 w-8 text-rose-600 dark:text-rose-400" />
          <h1 className="mt-3 text-base font-semibold text-slate-900 dark:text-slate-100">
            链接无效或已过期
          </h1>
          <p className="mt-2 text-sm text-slate-600 dark:text-slate-300">
            {data?.reason ?? '该重置链接已失效，请重新申请。'}
          </p>
          <Link
            to="/forgot-password"
            className="mt-4 inline-block rounded-lg bg-brand-600 px-4 py-2 text-sm font-medium text-white hover:bg-brand-700"
          >
            重新申请重置
          </Link>
        </div>
      </div>
    );
  }

  if (done) {
    return (
      <div className="mx-auto max-w-md px-4 py-16 text-center">
        <h1 className="text-lg font-semibold text-slate-900 dark:text-slate-100">
          密码已重置
        </h1>
        <p className="mt-2 text-sm text-slate-600 dark:text-slate-300">
          正在跳转到登录页…
        </p>
      </div>
    );
  }

  return (
    <div className="mx-auto max-w-md px-4 py-16">
      <div className="rounded-xl border border-slate-200 bg-white p-6 dark:border-slate-800 dark:bg-slate-900">
        <h1 className="text-xl font-semibold text-slate-900 dark:text-slate-100">
          重置密码
        </h1>
        {data.email && (
          <p className="mt-1 text-sm text-slate-500 dark:text-slate-400">
            账号：{data.email}
          </p>
        )}

        <form
          onSubmit={form.handleSubmit((values) => mutation.mutate(values))}
          className="mt-6 space-y-4"
          noValidate
        >
          <div>
            <label
              htmlFor="newPassword"
              className="block text-sm font-medium text-slate-700 dark:text-slate-200"
            >
              新密码
            </label>
            <input
              id="newPassword"
              type="password"
              autoComplete="new-password"
              placeholder="8-32 位，需同时包含字母与数字"
              {...form.register('newPassword')}
              className={cn(
                'mt-1.5 w-full rounded-lg border px-3 py-2 text-sm outline-none transition dark:bg-slate-800',
                form.formState.errors.newPassword
                  ? 'border-rose-400'
                  : 'border-slate-300 focus:border-brand-500 dark:border-slate-600',
              )}
            />
            {form.formState.errors.newPassword && (
              <p className="mt-1 text-xs text-rose-600 dark:text-rose-400">
                {form.formState.errors.newPassword.message}
              </p>
            )}
          </div>

          <div>
            <label
              htmlFor="confirmPassword"
              className="block text-sm font-medium text-slate-700 dark:text-slate-200"
            >
              确认新密码
            </label>
            <input
              id="confirmPassword"
              type="password"
              autoComplete="new-password"
              placeholder="再次输入新密码"
              {...form.register('confirmPassword')}
              className={cn(
                'mt-1.5 w-full rounded-lg border px-3 py-2 text-sm outline-none transition dark:bg-slate-800',
                form.formState.errors.confirmPassword
                  ? 'border-rose-400'
                  : 'border-slate-300 focus:border-brand-500 dark:border-slate-600',
              )}
            />
            {form.formState.errors.confirmPassword && (
              <p className="mt-1 text-xs text-rose-600 dark:text-rose-400">
                {form.formState.errors.confirmPassword.message}
              </p>
            )}
          </div>

          <button
            type="submit"
            disabled={mutation.isPending}
            className="w-full rounded-lg bg-brand-600 px-4 py-2.5 text-sm font-medium text-white transition hover:bg-brand-700 disabled:opacity-50"
          >
            {mutation.isPending ? '提交中…' : '重置密码'}
          </button>
        </form>
      </div>
    </div>
  );
}
