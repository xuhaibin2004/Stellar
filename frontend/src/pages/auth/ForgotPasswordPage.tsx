import { useState } from 'react';
import { Link } from 'react-router-dom';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { useMutation } from '@tanstack/react-query';
import { MailCheck } from 'lucide-react';
import { forgotPassword } from '@/api/auth';
import { cn } from '@/utils/cn';
import { toast } from 'sonner';

const schema = z.object({
  email: z.string().email('请输入有效的邮箱地址'),
});

type FormValues = z.infer<typeof schema>;

/** 找回密码页：提交邮箱后后端恒返回 accepted（防枚举）。 */
export function ForgotPasswordPage() {
  const [submitted, setSubmitted] = useState(false);

  const form = useForm<FormValues>({
    resolver: zodResolver(schema),
    defaultValues: { email: '' },
  });

  const mutation = useMutation({
    mutationFn: (values: FormValues) => forgotPassword(values.email),
    onSuccess: () => {
      setSubmitted(true);
      toast.success('如果该邮箱已注册，重置邮件已发送');
    },
    onError: (error: Error) => toast.error(error.message || '提交失败'),
  });

  if (submitted) {
    return (
      <div className="mx-auto max-w-md px-4 py-16">
        <div className="rounded-xl border border-slate-200 bg-white p-6 text-center dark:border-slate-800 dark:bg-slate-900">
          <div className="mx-auto mb-3 flex h-12 w-12 items-center justify-center rounded-full bg-emerald-50 text-emerald-600 dark:bg-emerald-950/50 dark:text-emerald-400">
            <MailCheck className="h-6 w-6" />
          </div>
          <h1 className="text-lg font-semibold text-slate-900 dark:text-slate-100">
            请查收邮件
          </h1>
          <p className="mt-2 text-sm text-slate-600 dark:text-slate-300">
            如果该邮箱已注册，我们已向它发送了重置密码邮件。
            请点击邮件中的链接完成重置（链接有有效期）。
          </p>
          <Link
            to="/login"
            className="mt-5 inline-block rounded-lg bg-brand-600 px-4 py-2 text-sm font-medium text-white hover:bg-brand-700"
          >
            返回登录
          </Link>
        </div>
      </div>
    );
  }

  return (
    <div className="mx-auto max-w-md px-4 py-16">
      <div className="rounded-xl border border-slate-200 bg-white p-6 dark:border-slate-800 dark:bg-slate-900">
        <h1 className="text-xl font-semibold text-slate-900 dark:text-slate-100">
          找回密码
        </h1>
        <p className="mt-1 text-sm text-slate-500 dark:text-slate-400">
          输入注册邮箱，我们会发送重置链接
        </p>

        <form
          onSubmit={form.handleSubmit((values) => mutation.mutate(values))}
          className="mt-6 space-y-4"
          noValidate
        >
          <div>
            <label
              htmlFor="email"
              className="block text-sm font-medium text-slate-700 dark:text-slate-200"
            >
              邮箱
            </label>
            <input
              id="email"
              type="email"
              autoComplete="email"
              placeholder="you@example.com"
              {...form.register('email')}
              className={cn(
                'mt-1.5 w-full rounded-lg border px-3 py-2 text-sm outline-none transition dark:bg-slate-800',
                form.formState.errors.email
                  ? 'border-rose-400 focus:border-rose-500'
                  : 'border-slate-300 focus:border-brand-500 dark:border-slate-600',
              )}
            />
            {form.formState.errors.email && (
              <p className="mt-1 text-xs text-rose-600 dark:text-rose-400">
                {form.formState.errors.email.message}
              </p>
            )}
          </div>

          <button
            type="submit"
            disabled={mutation.isPending}
            className="w-full rounded-lg bg-brand-600 px-4 py-2.5 text-sm font-medium text-white transition hover:bg-brand-700 disabled:opacity-50"
          >
            {mutation.isPending ? '发送中…' : '发送重置邮件'}
          </button>
        </form>

        <p className="mt-5 text-center text-sm text-slate-500 dark:text-slate-400">
          想起来了？
          <Link
            to="/login"
            className="ml-1 font-medium text-brand-600 hover:underline dark:text-brand-400"
          >
            返回登录
          </Link>
        </p>
      </div>
    </div>
  );
}
