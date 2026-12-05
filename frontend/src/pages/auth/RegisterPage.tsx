import { useEffect, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { useMutation } from '@tanstack/react-query';
import { Loader2, Mail } from 'lucide-react';
import { register, sendRegisterEmailCode } from '@/api/auth';
import { type ApiError, ErrorCode } from '@/types/api';
import { cn } from '@/utils/cn';
import { toast } from 'sonner';

/**
 * 校验规则与后端完全一致：
 * - 用户名 ^[a-zA-Z0-9_]{3,20}$
 * - 密码 8–32 位且同时包含字母与数字
 * - 验证码 ^\d{6}$
 */
const registerSchema = z.object({
  username: z
    .string()
    .regex(/^[a-zA-Z0-9_]{3,20}$/, '用户名为 3-20 位字母、数字或下划线'),
  email: z.string().email('请输入有效的邮箱地址'),
  emailCode: z
    .string()
    .regex(/^\d{6}$/, '请输入 6 位数字验证码'),
  password: z
    .string()
    .min(8, '密码至少 8 位')
    .max(32, '密码最多 32 位')
    .regex(/^(?=.*[A-Za-z])(?=.*\d).+$/, '密码必须同时包含字母与数字'),
});

type RegisterFormValues = z.infer<typeof registerSchema>;

/** 冷却截止时间戳的本地存储键（按邮箱区分，避免刷新页面重置）。 */
const COOLDOWN_KEY = 'new-stellar-email-code-cooldown';

function readCooldown(email: string): number {
  try {
    const raw = localStorage.getItem(COOLDOWN_KEY);
    if (!raw) return 0;
    const map = JSON.parse(raw) as Record<string, number>;
    return map[email] ?? 0;
  } catch {
    return 0;
  }
}

function writeCooldown(email: string, until: number): void {
  try {
    const raw = localStorage.getItem(COOLDOWN_KEY);
    const map = raw ? (JSON.parse(raw) as Record<string, number>) : {};
    map[email] = until;
    localStorage.setItem(COOLDOWN_KEY, JSON.stringify(map));
  } catch {
    // 忽略存储失败（隐私模式下 localStorage 可能不可用）
  }
}

/** 剩余秒数倒计时 hook。 */
function useCountdown(until: number): number {
  const [remaining, setRemaining] = useState(() =>
    Math.max(0, Math.ceil((until - Date.now()) / 1000)),
  );

  useEffect(() => {
    if (until <= Date.now()) {
      setRemaining(0);
      return;
    }
    const tick = () => {
      const left = Math.max(0, Math.ceil((until - Date.now()) / 1000));
      setRemaining(left);
    };
    tick();
    const timer = window.setInterval(tick, 1000);
    return () => window.clearInterval(timer);
  }, [until]);

  return remaining;
}

/** 注册页：邮箱验证码注册（不自动登录）。 */
export function RegisterPage() {
  const navigate = useNavigate();
  const [cooldownUntil, setCooldownUntil] = useState(0);

  const form = useForm<RegisterFormValues>({
    resolver: zodResolver(registerSchema),
    defaultValues: { username: '', email: '', emailCode: '', password: '' },
    mode: 'onBlur',
  });

  const email = form.watch('email');
  const remaining = useCountdown(cooldownUntil);

  // 邮箱变化时恢复该邮箱的冷却状态
  useEffect(() => {
    if (!email) return;
    const until = readCooldown(email);
    if (until > Date.now()) setCooldownUntil(until);
  }, [email]);

  const sendCode = useMutation({
    mutationFn: (emailValue: string) => sendRegisterEmailCode(emailValue),
    onSuccess: (res, emailValue) => {
      // 高危易错点：后端 long 序列化为字符串，必须 Number() 转换后再运算
      const seconds = Number(res.resendAfterSeconds);
      if (!Number.isFinite(seconds) || seconds <= 0) {
        toast.error('验证码发送成功，但倒计时取值异常');
        return;
      }
      const until = Date.now() + seconds * 1000;
      setCooldownUntil(until);
      writeCooldown(emailValue, until);

      const expires = Number(res.expiresInSeconds);
      toast.success(
        Number.isFinite(expires)
          ? `验证码已发送，${Math.round(expires / 60)} 分钟内有效`
          : '验证码已发送',
      );
    },
    onError: (error: ApiError) => {
      if (error.fieldErrors?.email) {
        form.setError('email', { message: error.fieldErrors.email });
        return;
      }
      toast.error(error.message);
    },
  });

  const registerMutation = useMutation({
    mutationFn: (values: RegisterFormValues) => register(values),
    onSuccess: (res) => {
      toast.success(`注册成功，欢迎你 ${res.username}，请登录`);
      navigate('/login', { replace: true });
    },
    onError: (error: ApiError) => {
      // 定向标红：20012 → 验证码；20001 → 用户名；20002 → 邮箱
      if (error.code === ErrorCode.REGISTER_CODE_INVALID) {
        form.setError('emailCode', { message: error.message });
        return;
      }
      if (error.code === ErrorCode.USERNAME_EXISTS) {
        form.setError('username', { message: error.message });
        return;
      }
      if (error.code === ErrorCode.EMAIL_EXISTS) {
        form.setError('email', { message: error.message });
        return;
      }
      if (error.fieldErrors) {
        for (const [field, message] of Object.entries(error.fieldErrors)) {
          if (
            field === 'username' ||
            field === 'email' ||
            field === 'emailCode' ||
            field === 'password'
          ) {
            form.setError(field, { message });
          }
        }
        return;
      }
      toast.error(error.message);
    },
  });

  const handleSendCode = () => {
    const emailValue = form.getValues('email');
    // 先校验邮箱再发码
    void form.trigger('email').then((valid) => {
      if (valid) sendCode.mutate(emailValue);
    });
  };

  const inputClass = (hasError: boolean) =>
    cn(
      'w-full rounded-lg border px-3 py-2 text-sm outline-none transition dark:bg-slate-800',
      hasError
        ? 'border-rose-400 focus:border-rose-500'
        : 'border-slate-300 focus:border-brand-500 dark:border-slate-600',
    );

  return (
    <div className="mx-auto max-w-md px-4 py-12">
      <div className="rounded-xl border border-slate-200 bg-white p-6 shadow-xs dark:border-slate-800 dark:bg-slate-900">
        <h1 className="text-xl font-semibold text-slate-900 dark:text-slate-100">
          注册繁星阁
        </h1>
        <p className="mt-1 text-sm text-slate-500 dark:text-slate-400">
          使用邮箱验证码完成注册
        </p>

        <form
          onSubmit={form.handleSubmit((values) => registerMutation.mutate(values))}
          className="mt-6 space-y-4"
          noValidate
        >
          {/* 用户名 */}
          <div>
            <label
              htmlFor="username"
              className="block text-sm font-medium text-slate-700 dark:text-slate-200"
            >
              用户名
            </label>
            <input
              id="username"
              type="text"
              autoComplete="username"
              placeholder="3-20 位字母、数字或下划线"
              {...form.register('username')}
              className={cn('mt-1.5', inputClass(!!form.formState.errors.username))}
            />
            {form.formState.errors.username && (
              <p className="mt-1 text-xs text-rose-600 dark:text-rose-400">
                {form.formState.errors.username.message}
              </p>
            )}
          </div>

          {/* 邮箱 */}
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
              className={cn('mt-1.5', inputClass(!!form.formState.errors.email))}
            />
            {form.formState.errors.email && (
              <p className="mt-1 text-xs text-rose-600 dark:text-rose-400">
                {form.formState.errors.email.message}
              </p>
            )}
          </div>

          {/* 验证码 */}
          <div>
            <label
              htmlFor="emailCode"
              className="block text-sm font-medium text-slate-700 dark:text-slate-200"
            >
              邮箱验证码
            </label>
            <div className="mt-1.5 flex gap-2">
              <input
                id="emailCode"
                type="text"
                inputMode="numeric"
                autoComplete="one-time-code"
                maxLength={6}
                placeholder="6 位数字"
                {...form.register('emailCode')}
                className={cn('flex-1', inputClass(!!form.formState.errors.emailCode))}
              />
              <button
                type="button"
                onClick={handleSendCode}
                disabled={sendCode.isPending || remaining > 0}
                className="inline-flex shrink-0 items-center gap-1.5 rounded-lg border border-slate-300 px-3 py-2 text-sm font-medium text-slate-700 transition hover:bg-slate-50 disabled:cursor-not-allowed disabled:opacity-50 dark:border-slate-600 dark:text-slate-200 dark:hover:bg-slate-800"
              >
                {sendCode.isPending ? (
                  <Loader2 className="h-4 w-4 animate-spin" />
                ) : (
                  <Mail className="h-4 w-4" />
                )}
                {remaining > 0 ? `${remaining}s 后重发` : '发送验证码'}
              </button>
            </div>
            {form.formState.errors.emailCode && (
              <p className="mt-1 text-xs text-rose-600 dark:text-rose-400">
                {form.formState.errors.emailCode.message}
              </p>
            )}
          </div>

          {/* 密码 */}
          <div>
            <label
              htmlFor="password"
              className="block text-sm font-medium text-slate-700 dark:text-slate-200"
            >
              密码
            </label>
            <input
              id="password"
              type="password"
              autoComplete="new-password"
              placeholder="8-32 位，需同时包含字母与数字"
              {...form.register('password')}
              className={cn('mt-1.5', inputClass(!!form.formState.errors.password))}
            />
            {form.formState.errors.password && (
              <p className="mt-1 text-xs text-rose-600 dark:text-rose-400">
                {form.formState.errors.password.message}
              </p>
            )}
          </div>

          <button
            type="submit"
            disabled={registerMutation.isPending}
            className="w-full rounded-lg bg-brand-600 px-4 py-2.5 text-sm font-medium text-white transition hover:bg-brand-700 disabled:cursor-not-allowed disabled:opacity-50"
          >
            {registerMutation.isPending ? '注册中…' : '注册'}
          </button>
        </form>

        <p className="mt-5 text-center text-sm text-slate-500 dark:text-slate-400">
          已有账号？
          <Link
            to="/login"
            className="ml-1 font-medium text-brand-600 hover:underline dark:text-brand-400"
          >
            去登录
          </Link>
        </p>
      </div>
    </div>
  );
}
