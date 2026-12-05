import { useEffect, useRef, useState } from 'react';
import { Link, useNavigate, useSearchParams } from 'react-router-dom';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { useMutation } from '@tanstack/react-query';
import { QRCodeSVG } from 'qrcode.react';
import { AlertCircle, Check, Copy, Download, KeyRound, Loader2, ShieldCheck } from 'lucide-react';
import { enableTwoFactorEnroll, login, setupTwoFactorEnroll, verifyTwoFactor } from '@/api/auth';
import type { LoginResponse } from '@/types/auth';
import { useAuthStore } from '@/stores/authStore';
import { type ApiError, ErrorCode } from '@/types/api';
import { cn } from '@/utils/cn';
import { toast } from 'sonner';

/** 登录表单校验：账号必填，密码必填（具体规则由后端裁决）。 */
const loginSchema = z.object({
  account: z.string().min(1, '请输入账号（用户名或邮箱）'),
  password: z.string().min(1, '请输入密码'),
});

type LoginFormValues = z.infer<typeof loginSchema>;

/** 登录页内部状态机。 */
type Stage =
  | { kind: 'credentials' }
  | { kind: 'twoFactor'; challengeToken: string; expiresIn: number }
  | { kind: 'enroll'; challengeToken: string }
  | { kind: 'recoveryCodes'; codes: string[]; remaining: number | null };

/** 一次性恢复码保存弹窗：不可误触关闭。 */
function RecoveryCodesModal({
  codes,
  onDone,
}: {
  codes: string[];
  onDone: () => void;
}) {
  const [acknowledged, setAcknowledged] = useState(false);
  const [copied, setCopied] = useState(false);

  const copyAll = async () => {
    try {
      await navigator.clipboard.writeText(codes.join('\n'));
      setCopied(true);
      toast.success('恢复码已复制');
      window.setTimeout(() => setCopied(false), 2000);
    } catch {
      toast.error('复制失败，请手动选择复制');
    }
  };

  const download = () => {
    const blob = new Blob(
      [
        `New Stellar（繁星阁）两步验证恢复码\n生成时间：${new Date().toLocaleString('zh-CN')}\n\n${codes.join('\n')}\n\n请妥善保管，每个恢复码仅可使用一次。\n`,
      ],
      { type: 'text/plain;charset=utf-8' },
    );
    const url = URL.createObjectURL(blob);
    const link = document.createElement('a');
    link.href = url;
    link.download = 'new-stellar-recovery-codes.txt';
    link.click();
    URL.revokeObjectURL(url);
  };

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/70 p-4 backdrop-blur-xs"
      role="dialog"
      aria-modal="true"
      aria-labelledby="recovery-title"
    >
      <div className="flex max-h-[90vh] w-full max-w-lg flex-col rounded-xl border border-slate-200 bg-white shadow-2xl dark:border-slate-700 dark:bg-slate-900">
        <div className="border-b border-slate-200 p-5 dark:border-slate-800">
          <div className="flex items-center gap-2 text-amber-600 dark:text-amber-400">
            <AlertCircle className="h-5 w-5" />
            <h2
              id="recovery-title"
              className="text-base font-semibold text-slate-900 dark:text-slate-100"
            >
              请立即保存恢复码
            </h2>
          </div>
          <p className="mt-2 text-sm text-slate-600 dark:text-slate-300">
            这 10 个恢复码<strong>仅此一次显示</strong>，关闭后无法再次查看。
            当验证器不可用时可用它登录，每个恢复码只能使用一次。
          </p>
        </div>

        <div className="min-h-0 flex-1 overflow-y-auto p-5">
          <div className="grid grid-cols-2 gap-2 rounded-lg bg-slate-50 p-3 font-mono text-sm dark:bg-slate-800">
            {codes.map((code) => (
              <div
                key={code}
                className="rounded bg-white px-2 py-1.5 text-center text-slate-800 select-all dark:bg-slate-900 dark:text-slate-200"
              >
                {code}
              </div>
            ))}
          </div>

          <div className="mt-4 flex gap-2">
            <button
              type="button"
              onClick={copyAll}
              className="inline-flex flex-1 items-center justify-center gap-1.5 rounded-lg border border-slate-300 px-3 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50 dark:border-slate-600 dark:text-slate-200 dark:hover:bg-slate-800"
            >
              {copied ? <Check className="h-4 w-4" /> : <Copy className="h-4 w-4" />}
              {copied ? '已复制' : '一键复制'}
            </button>
            <button
              type="button"
              onClick={download}
              className="inline-flex flex-1 items-center justify-center gap-1.5 rounded-lg border border-slate-300 px-3 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50 dark:border-slate-600 dark:text-slate-200 dark:hover:bg-slate-800"
            >
              <Download className="h-4 w-4" />
              下载 .txt
            </button>
          </div>
        </div>

        <div className="border-t border-slate-200 p-5 dark:border-slate-800">
          <label className="flex cursor-pointer items-start gap-2 text-sm text-slate-700 dark:text-slate-200">
            <input
              type="checkbox"
              checked={acknowledged}
              onChange={(event) => setAcknowledged(event.target.checked)}
              className="mt-0.5 rounded border-slate-300"
            />
            <span>我已安全保存恢复码（关闭后无法再次查看）</span>
          </label>
          <button
            type="button"
            onClick={onDone}
            disabled={!acknowledged}
            className="mt-4 w-full rounded-lg bg-brand-600 px-4 py-2 text-sm font-medium text-white transition hover:bg-brand-700 disabled:cursor-not-allowed disabled:opacity-40"
          >
            完成并进入首页
          </button>
        </div>
      </div>
    </div>
  );
}

/**
 * 登录页：账号密码 + 2FA 挑战 + 强制 2FA 注册三态状态机。
 *
 * 态 A：!twoFactorRequired → 写入 authStore → 跳 redirect 或 /
 * 态 B：twoFactorRequired && !twoFactorEnrollRequired → 验证码输入（6 位 TOTP 或 16 位恢复码）
 * 态 C：twoFactorRequired && twoFactorEnrollRequired → 强制注册（二维码 + secret → 验证 → 恢复码弹窗）
 */
export function LoginPage() {
  const navigate = useNavigate();
  const [searchParams] = useSearchParams();
  const setSession = useAuthStore((state) => state.setSession);
  const [stage, setStage] = useState<Stage>({ kind: 'credentials' });

  const redirectParam = searchParams.get('redirect');
  const redirect =
    redirectParam && redirectParam.startsWith('/') && !redirectParam.startsWith('//')
      ? redirectParam
      : '/';

  const form = useForm<LoginFormValues>({
    resolver: zodResolver(loginSchema),
    defaultValues: { account: '', password: '' },
  });

  /** 处理登录成功（写入 store 并跳转）。 */
  const completeLogin = (res: LoginResponse) => {
    if (!res.accessToken || !res.refreshToken || !res.user) return;
    setSession({
      accessToken: res.accessToken,
      refreshToken: res.refreshToken,
      user: res.user,
    });
  };

  /** 根据登录响应推进状态机。 */
  const handleLoginResponse = (res: LoginResponse) => {
    if (!res.twoFactorRequired) {
      // 态 A：正常成功
      completeLogin(res);
      toast.success('登录成功');
      navigate(redirect, { replace: true });
      return;
    }

    if (res.twoFactorEnrollRequired) {
      // 态 C：强制 2FA 注册
      setStage({ kind: 'enroll', challengeToken: res.challengeToken ?? '' });
      return;
    }

    // 态 B：常规 2FA 挑战
    setStage({
      kind: 'twoFactor',
      challengeToken: res.challengeToken ?? '',
      expiresIn: res.challengeExpiresIn,
    });
  };

  const loginMutation = useMutation({
    mutationFn: (values: LoginFormValues) => login(values),
    onSuccess: handleLoginResponse,
    onError: (error: ApiError) => {
      // 字段级错误标红
      if (error.code === ErrorCode.VALIDATION_FAILED && error.fieldErrors) {
        for (const [field, message] of Object.entries(error.fieldErrors)) {
          if (field === 'account' || field === 'password') {
            form.setError(field, { message });
          }
        }
        return;
      }
      // 封禁提示：引导申诉
      if (error.code === ErrorCode.ACCOUNT_DISABLED) {
        toast.error('账号已被禁用或封禁，如有异议可前往申诉');
        return;
      }
      toast.error(error.message);
    },
  });

  // ===== 态 B：2FA 验证 =====
  const [twoFactorCode, setTwoFactorCode] = useState('');
  const verifyMutation = useMutation({
    mutationFn: ({ challengeToken, code }: { challengeToken: string; code: string }) =>
      verifyTwoFactor(challengeToken, code),
    onSuccess: (res) => {
      completeLogin(res);
      // 使用了恢复码：醒目提示剩余数量
      if (res.usedRecoveryCode) {
        setStage({
          kind: 'recoveryCodes',
          codes: [],
          remaining: res.recoveryCodesRemaining,
        });
        return;
      }
      toast.success('登录成功');
      navigate(redirect, { replace: true });
    },
    onError: (error: ApiError) => toast.error(error.message),
  });

  // ===== 态 C：强制 2FA 注册 =====
  const [enrollData, setEnrollData] = useState<Awaited<
    ReturnType<typeof setupTwoFactorEnroll>
  > | null>(null);
  const [enrollCode, setEnrollCode] = useState('');
  const setupRequested = useRef(false);

  const enrollChallengeToken =
    stage.kind === 'enroll' ? stage.challengeToken : '';

  useEffect(() => {
    if (stage.kind !== 'enroll' || setupRequested.current || !enrollChallengeToken) {
      return;
    }
    // 守卫：防止 StrictMode 双重调用
    setupRequested.current = true;
    setupTwoFactorEnroll(enrollChallengeToken)
      .then(setEnrollData)
      .catch((error: Error) => {
        toast.error(error.message || '获取两步验证密钥失败');
        setupRequested.current = false;
      });
  }, [stage.kind, enrollChallengeToken]);

  const enableMutation = useMutation({
    mutationFn: ({ challengeToken, code }: { challengeToken: string; code: string }) =>
      enableTwoFactorEnroll(challengeToken, code),
    onSuccess: (res) => {
      setSession({
        accessToken: res.accessToken,
        refreshToken: res.refreshToken,
        user: res.user,
      });
      setStage({
        kind: 'recoveryCodes',
        codes: res.recoveryCodes,
        remaining: res.recoveryCodesRemaining,
      });
    },
    onError: (error: ApiError) => toast.error(error.message),
  });

  // ===== 恢复码弹窗（态 B 用恢复码登录时只提示剩余数量） =====
  if (stage.kind === 'recoveryCodes') {
    if (stage.codes.length > 0) {
      return (
        <RecoveryCodesModal
          codes={stage.codes}
          onDone={() => navigate(redirect, { replace: true })}
        />
      );
    }
    return (
      <div className="mx-auto max-w-md px-4 py-16">
        <div className="rounded-xl border border-amber-200 bg-amber-50 p-6 dark:border-amber-900/50 dark:bg-amber-950/30">
          <div className="flex items-center gap-2 text-amber-700 dark:text-amber-300">
            <KeyRound className="h-5 w-5" />
            <h1 className="text-base font-semibold">已使用恢复码登录</h1>
          </div>
          <p className="mt-2 text-sm text-slate-600 dark:text-slate-300">
            你本次使用了恢复码登录。
            {stage.remaining !== null && (
              <>
                剩余可用恢复码：
                <strong className="mx-1 text-amber-700 dark:text-amber-300">
                  {stage.remaining}
                </strong>
                个。建议尽快重新生成恢复码。
              </>
            )}
          </p>
          <button
            type="button"
            onClick={() => navigate(redirect, { replace: true })}
            className="mt-4 w-full rounded-lg bg-brand-600 px-4 py-2 text-sm font-medium text-white hover:bg-brand-700"
          >
            继续
          </button>
        </div>
      </div>
    );
  }

  // ===== 态 C：强制 2FA 注册界面 =====
  if (stage.kind === 'enroll') {
    return (
      <div className="mx-auto max-w-lg px-4 py-10">
        <div className="rounded-xl border border-slate-200 bg-white p-6 dark:border-slate-800 dark:bg-slate-900">
          <div className="flex items-center gap-2 text-brand-600 dark:text-brand-400">
            <ShieldCheck className="h-5 w-5" />
            <h1 className="text-lg font-semibold text-slate-900 dark:text-slate-100">
              设置两步验证
            </h1>
          </div>
          <p className="mt-2 text-sm text-slate-600 dark:text-slate-300">
            你的账号要求启用两步验证。请使用身份验证器 App（如 Google
            Authenticator、1Password）扫描下方二维码。
          </p>

          {!enrollData ? (
            <div className="flex items-center justify-center py-12">
              <Loader2 className="h-6 w-6 animate-spin text-slate-400" />
            </div>
          ) : (
            <>
              <div className="mt-5 flex justify-center rounded-lg bg-white p-4">
                <QRCodeSVG value={enrollData.otpauthUri} size={180} level="M" />
              </div>

              <div className="mt-4">
                <p className="text-xs text-slate-500 dark:text-slate-400">
                  无法扫码？手动输入密钥：
                </p>
                <code className="mt-1 block break-all rounded-lg bg-slate-100 px-3 py-2 font-mono text-xs text-slate-800 select-all dark:bg-slate-800 dark:text-slate-200">
                  {enrollData.secret}
                </code>
              </div>

              <div className="mt-5">
                <label
                  htmlFor="enroll-code"
                  className="block text-sm font-medium text-slate-700 dark:text-slate-200"
                >
                  输入验证器显示的 6 位动态码
                </label>
                <input
                  id="enroll-code"
                  type="text"
                  inputMode="numeric"
                  autoComplete="one-time-code"
                  maxLength={6}
                  value={enrollCode}
                  onChange={(event) =>
                    setEnrollCode(event.target.value.replace(/\D/g, ''))
                  }
                  placeholder="123456"
                  className="mt-1.5 w-full rounded-lg border border-slate-300 px-3 py-2 text-center font-mono text-lg tracking-widest outline-none focus:border-brand-500 dark:border-slate-600 dark:bg-slate-800"
                />
              </div>

              <button
                type="button"
                onClick={() =>
                  enableMutation.mutate({
                    challengeToken: stage.challengeToken,
                    code: enrollCode,
                  })
                }
                disabled={enableMutation.isPending || enrollCode.length !== 6}
                className="mt-5 w-full rounded-lg bg-brand-600 px-4 py-2.5 text-sm font-medium text-white transition hover:bg-brand-700 disabled:cursor-not-allowed disabled:opacity-50"
              >
                {enableMutation.isPending ? '验证中…' : '验证并启用'}
              </button>
            </>
          )}
        </div>
      </div>
    );
  }

  // ===== 态 B：2FA 验证码输入 =====
  if (stage.kind === 'twoFactor') {
    return (
      <div className="mx-auto max-w-md px-4 py-16">
        <div className="rounded-xl border border-slate-200 bg-white p-6 dark:border-slate-800 dark:bg-slate-900">
          <div className="flex items-center gap-2 text-brand-600 dark:text-brand-400">
            <ShieldCheck className="h-5 w-5" />
            <h1 className="text-lg font-semibold text-slate-900 dark:text-slate-100">
              两步验证
            </h1>
          </div>
          <p className="mt-2 text-sm text-slate-600 dark:text-slate-300">
            请输入验证器 App 显示的 6 位动态码，或使用恢复码登录
            （格式 <code className="text-xs">XXXX-XXXX-XXXX-XXXX</code>）。
          </p>

          <input
            type="text"
            autoComplete="one-time-code"
            autoFocus
            value={twoFactorCode}
            onChange={(event) => setTwoFactorCode(event.target.value)}
            placeholder="6 位动态码或恢复码"
            className="mt-4 w-full rounded-lg border border-slate-300 px-3 py-2.5 text-center font-mono tracking-wider outline-none focus:border-brand-500 dark:border-slate-600 dark:bg-slate-800"
          />

          <button
            type="button"
            onClick={() =>
              verifyMutation.mutate({
                challengeToken: stage.challengeToken,
                code: twoFactorCode.trim(),
              })
            }
            disabled={verifyMutation.isPending || twoFactorCode.trim().length === 0}
            className="mt-4 w-full rounded-lg bg-brand-600 px-4 py-2.5 text-sm font-medium text-white transition hover:bg-brand-700 disabled:cursor-not-allowed disabled:opacity-50"
          >
            {verifyMutation.isPending ? '验证中…' : '验证并登录'}
          </button>

          <button
            type="button"
            onClick={() => setStage({ kind: 'credentials' })}
            className="mt-3 w-full text-center text-sm text-slate-500 hover:text-slate-700 dark:text-slate-400"
          >
            返回重新登录
          </button>
        </div>
      </div>
    );
  }

  // ===== 态 A：账号密码登录 =====
  return (
    <div className="mx-auto max-w-md px-4 py-12">
      <div className="rounded-xl border border-slate-200 bg-white p-6 shadow-xs dark:border-slate-800 dark:bg-slate-900">
        <h1 className="text-xl font-semibold text-slate-900 dark:text-slate-100">
          登录繁星阁
        </h1>
        <p className="mt-1 text-sm text-slate-500 dark:text-slate-400">
          欢迎回来
        </p>

        <form
          onSubmit={form.handleSubmit((values) => loginMutation.mutate(values))}
          className="mt-6 space-y-4"
          noValidate
        >
          <div>
            <label
              htmlFor="account"
              className="block text-sm font-medium text-slate-700 dark:text-slate-200"
            >
              账号
            </label>
            <input
              id="account"
              type="text"
              autoComplete="username"
              placeholder="用户名或邮箱"
              {...form.register('account')}
              className={cn(
                'mt-1.5 w-full rounded-lg border px-3 py-2 text-sm outline-none transition dark:bg-slate-800',
                form.formState.errors.account
                  ? 'border-rose-400 focus:border-rose-500'
                  : 'border-slate-300 focus:border-brand-500 dark:border-slate-600',
              )}
            />
            {form.formState.errors.account && (
              <p className="mt-1 text-xs text-rose-600 dark:text-rose-400">
                {form.formState.errors.account.message}
              </p>
            )}
          </div>

          <div>
            <div className="flex items-center justify-between">
              <label
                htmlFor="password"
                className="block text-sm font-medium text-slate-700 dark:text-slate-200"
              >
                密码
              </label>
              <Link
                to="/forgot-password"
                className="text-xs text-brand-600 hover:underline dark:text-brand-400"
              >
                忘记密码？
              </Link>
            </div>
            <input
              id="password"
              type="password"
              autoComplete="current-password"
              placeholder="请输入密码"
              {...form.register('password')}
              className={cn(
                'mt-1.5 w-full rounded-lg border px-3 py-2 text-sm outline-none transition dark:bg-slate-800',
                form.formState.errors.password
                  ? 'border-rose-400 focus:border-rose-500'
                  : 'border-slate-300 focus:border-brand-500 dark:border-slate-600',
              )}
            />
            {form.formState.errors.password && (
              <p className="mt-1 text-xs text-rose-600 dark:text-rose-400">
                {form.formState.errors.password.message}
              </p>
            )}
          </div>

          <button
            type="submit"
            disabled={loginMutation.isPending}
            className="w-full rounded-lg bg-brand-600 px-4 py-2.5 text-sm font-medium text-white transition hover:bg-brand-700 disabled:cursor-not-allowed disabled:opacity-50"
          >
            {loginMutation.isPending ? '登录中…' : '登录'}
          </button>
        </form>

        <p className="mt-5 text-center text-sm text-slate-500 dark:text-slate-400">
          还没有账号？
          <Link
            to="/register"
            className="ml-1 font-medium text-brand-600 hover:underline dark:text-brand-400"
          >
            立即注册
          </Link>
        </p>
      </div>
    </div>
  );
}
