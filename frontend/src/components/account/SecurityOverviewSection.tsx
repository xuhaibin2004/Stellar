import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import {
  CheckCircle2,
  Clock,
  KeyRound,
  Link2,
  Mail,
  ShieldAlert,
  Unlink,
} from 'lucide-react';
import {
  changePassword,
  getGitHubBindAuthorizeUrl,
  requestEmailChange,
  requestEmailVerification,
  setInitialPassword,
  unbindGitHubOAuth,
} from '@/api/account';
import { ConfirmDialog } from '@/components/common/ConfirmDialog';
import { OAUTH_INTENT_STORAGE_KEY } from '@/pages/auth/OAuthCallbackPage';
import { useAuthStore } from '@/stores/authStore';
import { useRealtimeStore } from '@/stores/realtimeStore';
import type { AccountSecurityResponse } from '@/types/account';
import { type ApiError, ErrorCode } from '@/types/api';
import { formatDateTime } from '@/utils/format';
import { resolveAssetUrl } from '@/utils/asset';
import { cn } from '@/utils/cn';
import { toast } from 'sonner';

const passwordRule = z
  .string()
  .min(8, '密码至少 8 位')
  .max(32, '密码最多 32 位')
  .regex(/^(?=.*[A-Za-z])(?=.*\d).+$/, '密码必须同时包含字母与数字');

const changeEmailSchema = z.object({
  newEmail: z
    .string()
    .min(1, '新邮箱不能为空')
    .email('请输入有效的邮箱地址')
    .max(128, '邮箱最多 128 个字符'),
  password: z
    .string()
    .min(1, '请输入当前登录密码')
    .max(32, '密码最多 32 个字符'),
});

const changePasswordSchema = z
  .object({
    currentPassword: z
      .string()
      .min(1, '请输入当前密码')
      .max(32, '密码最多 32 个字符'),
    newPassword: passwordRule,
    confirmPassword: z.string().min(1, '请再次输入新密码'),
  })
  .refine((v) => v.newPassword === v.confirmPassword, {
    message: '两次输入的新密码不一致',
    path: ['confirmPassword'],
  });

const setPasswordSchema = z
  .object({
    newPassword: passwordRule,
    confirmPassword: z.string().min(1, '请再次输入密码'),
  })
  .refine((v) => v.newPassword === v.confirmPassword, {
    message: '两次输入的密码不一致',
    path: ['confirmPassword'],
  });

type ChangeEmailValues = z.infer<typeof changeEmailSchema>;
type ChangePasswordValues = z.infer<typeof changePasswordSchema>;
type SetPasswordValues = z.infer<typeof setPasswordSchema>;

/** 账号安全概览分区：邮箱验证/换绑、改密/初始设密、GitHub 绑定解绑。 */
export function SecurityOverviewSection({
  security,
}: {
  security: AccountSecurityResponse;
}) {
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const [unbindOpen, setUnbindOpen] = useState(false);

  const githubBinding = security.oauthBindings.find(
    (b) => b.provider.toUpperCase() === 'GITHUB',
  );
  const canUnbindGithub =
    security.hasPassword || security.oauthBindings.length > 1;

  // ===== 邮箱验证与换绑 =====
  const verifyEmailMutation = useMutation({
    mutationFn: requestEmailVerification,
    onSuccess: (res) => {
      toast.success(
        `验证邮件已发送，请在 ${formatDateTime(res.expiresAt)} 前查收确认`,
      );
    },
    onError: (error: ApiError) => toast.error(error.message),
  });

  const emailForm = useForm<ChangeEmailValues>({
    resolver: zodResolver(changeEmailSchema),
    defaultValues: { newEmail: '', password: '' },
  });

  const changeEmailMutation = useMutation({
    mutationFn: requestEmailChange,
    onSuccess: (res) => {
      emailForm.reset();
      toast.success(
        `换绑确认邮件已发送至新邮箱，有效期至 ${formatDateTime(res.expiresAt)}`,
      );
      void queryClient.invalidateQueries({ queryKey: ['account-security'] });
    },
    onError: (error: ApiError) => {
      if (error.code === ErrorCode.VALIDATION_FAILED && error.fieldErrors) {
        if (error.fieldErrors.newEmail) {
          emailForm.setError('newEmail', { message: error.fieldErrors.newEmail });
        }
        if (error.fieldErrors.password) {
          emailForm.setError('password', { message: error.fieldErrors.password });
        }
        return;
      }
      if (error.code === ErrorCode.EMAIL_EXISTS) {
        emailForm.setError('newEmail', { message: error.message });
      }
    },
  });

  // ===== 改密 / 首次设密 =====
  const changePwdForm = useForm<ChangePasswordValues>({
    resolver: zodResolver(changePasswordSchema),
    defaultValues: {
      currentPassword: '',
      newPassword: '',
      confirmPassword: '',
    },
  });

  const changePwdMutation = useMutation({
    mutationFn: (values: ChangePasswordValues) =>
      changePassword({
        currentPassword: values.currentPassword,
        newPassword: values.newPassword,
      }),
    onSuccess: (res) => {
      if (res.reloginRequired) {
        toast.success('密码已修改，所有设备已安全下线，请重新登录');
        useAuthStore.getState().clear();
        useRealtimeStore.getState().reset();
        queryClient.clear();
        navigate('/login', { replace: true });
      } else {
        changePwdForm.reset();
        toast.success('密码已修改');
      }
    },
    onError: (error: ApiError) => {
      if (error.code === ErrorCode.BAD_CREDENTIALS) {
        changePwdForm.setError('currentPassword', { message: error.message });
        return;
      }
      if (error.code === ErrorCode.VALIDATION_FAILED && error.fieldErrors) {
        if (error.fieldErrors.currentPassword) {
          changePwdForm.setError('currentPassword', {
            message: error.fieldErrors.currentPassword,
          });
        }
        if (error.fieldErrors.newPassword) {
          changePwdForm.setError('newPassword', {
            message: error.fieldErrors.newPassword,
          });
        }
      }
    },
  });

  const setPwdForm = useForm<SetPasswordValues>({
    resolver: zodResolver(setPasswordSchema),
    defaultValues: { newPassword: '', confirmPassword: '' },
  });

  const setPwdMutation = useMutation({
    mutationFn: (values: SetPasswordValues) =>
      setInitialPassword({ newPassword: values.newPassword }),
    onSuccess: () => {
      setPwdForm.reset();
      toast.success('初始登录密码设置成功，现在可换绑邮箱或解绑第三方账号');
      void queryClient.invalidateQueries({ queryKey: ['account-security'] });
    },
    onError: (error: ApiError) => {
      if (error.code === ErrorCode.VALIDATION_FAILED && error.fieldErrors?.newPassword) {
        setPwdForm.setError('newPassword', {
          message: error.fieldErrors.newPassword,
        });
      }
    },
  });

  // ===== OAuth 绑定 / 解绑 =====
  const bindGithubMutation = useMutation({
    mutationFn: getGitHubBindAuthorizeUrl,
    onSuccess: (res) => {
      window.sessionStorage.setItem(OAUTH_INTENT_STORAGE_KEY, 'bind');
      window.location.assign(res.authorizeUrl);
    },
    onError: () => {
      window.sessionStorage.removeItem(OAUTH_INTENT_STORAGE_KEY);
    },
  });

  const unbindGithubMutation = useMutation({
    mutationFn: unbindGitHubOAuth,
    onSuccess: () => {
      setUnbindOpen(false);
      toast.success('已解绑 GitHub 账号');
      void queryClient.invalidateQueries({ queryKey: ['account-security'] });
      void queryClient.invalidateQueries({ queryKey: ['oauth-bindings'] });
    },
  });

  const inputClass = (hasError: boolean) =>
    cn(
      'mt-1.5 w-full rounded-lg border px-3 py-2 text-sm outline-none transition dark:bg-slate-800',
      hasError
        ? 'border-rose-400 focus:border-rose-500'
        : 'border-slate-300 focus:border-brand-500 dark:border-slate-600',
    );

  return (
    <div className="space-y-6">
      {/* 1. 邮箱验证与换绑 */}
      <section className="rounded-xl border border-slate-200 bg-white p-6 dark:border-slate-800 dark:bg-slate-900">
        <div className="flex flex-wrap items-start justify-between gap-3">
          <div className="flex items-center gap-2">
            <Mail className="h-5 w-5 text-brand-600 dark:text-brand-400" />
            <h2 className="text-base font-semibold text-slate-900 dark:text-slate-100">
              绑定邮箱
            </h2>
          </div>

          {security.email && (
            <span
              className={cn(
                'inline-flex items-center gap-1 rounded-full px-2.5 py-0.5 text-xs font-medium',
                security.emailVerified
                  ? 'bg-emerald-50 text-emerald-700 dark:bg-emerald-950/60 dark:text-emerald-300'
                  : 'bg-amber-50 text-amber-700 dark:bg-amber-950/60 dark:text-amber-300',
              )}
            >
              {security.emailVerified ? (
                <>
                  <CheckCircle2 className="h-3.5 w-3.5" />
                  已验证
                </>
              ) : (
                <>
                  <ShieldAlert className="h-3.5 w-3.5" />
                  未验证
                </>
              )}
            </span>
          )}
        </div>

        <div className="mt-3 flex flex-wrap items-center justify-between gap-3 rounded-lg bg-slate-50 px-4 py-3 text-sm dark:bg-slate-800/70">
          <div>
            <span className="font-medium text-slate-900 dark:text-slate-100">
              {security.email ?? '尚未绑定邮箱'}
            </span>
            {security.emailVerified && security.emailVerifiedAt && (
              <p className="mt-0.5 text-xs text-slate-500 dark:text-slate-400">
                验证于 {formatDateTime(security.emailVerifiedAt)}
              </p>
            )}
          </div>

          {security.email && !security.emailVerified && (
            <button
              type="button"
              onClick={() => verifyEmailMutation.mutate()}
              disabled={verifyEmailMutation.isPending}
              className="rounded-lg bg-brand-600 px-3 py-1.5 text-xs font-medium text-white hover:bg-brand-700 disabled:opacity-50"
            >
              {verifyEmailMutation.isPending ? '发送中…' : '发送验证邮件'}
            </button>
          )}
        </div>

        {security.pendingEmail && (
          <div className="mt-3 flex items-start gap-2 rounded-lg border border-amber-200 bg-amber-50 p-3 text-xs text-amber-800 dark:border-amber-900/50 dark:bg-amber-950/30 dark:text-amber-300">
            <Clock className="mt-0.5 h-4 w-4 shrink-0" />
            <div>
              待确认换绑的新邮箱：<strong>{security.pendingEmail}</strong>
              {security.pendingEmailExpiresAt && (
                <span className="ml-1">
                  （请在 {formatDateTime(security.pendingEmailExpiresAt)} 前点击新邮箱内确认链接完成换绑）
                </span>
              )}
            </div>
          </div>
        )}

        <div className="mt-5 border-t border-slate-100 pt-5 dark:border-slate-800">
          <h3 className="text-sm font-medium text-slate-900 dark:text-slate-100">
            更换 / 绑定新邮箱
          </h3>
          {!security.hasPassword ? (
            <p className="mt-2 rounded-lg border border-amber-200 bg-amber-50 p-3 text-xs text-amber-800 dark:border-amber-900/50 dark:bg-amber-950/30 dark:text-amber-300">
              你的账号尚未设置本地登录密码，请在下方先设置初始密码后再发起邮箱换绑。
            </p>
          ) : (
            <form
              onSubmit={emailForm.handleSubmit((values) =>
                changeEmailMutation.mutate(values),
              )}
              className="mt-3 grid gap-3 sm:grid-cols-2"
              noValidate
            >
              <div>
                <label
                  htmlFor="change-email-new"
                  className="block text-xs font-medium text-slate-600 dark:text-slate-300"
                >
                  新邮箱地址
                </label>
                <input
                  id="change-email-new"
                  type="email"
                  placeholder="new@example.com"
                  {...emailForm.register('newEmail')}
                  className={inputClass(!!emailForm.formState.errors.newEmail)}
                />
                {emailForm.formState.errors.newEmail && (
                  <p className="mt-1 text-xs text-rose-600 dark:text-rose-400">
                    {emailForm.formState.errors.newEmail.message}
                  </p>
                )}
              </div>

              <div>
                <label
                  htmlFor="change-email-pwd"
                  className="block text-xs font-medium text-slate-600 dark:text-slate-300"
                >
                  当前登录密码
                </label>
                <input
                  id="change-email-pwd"
                  type="password"
                  placeholder="请输入当前密码"
                  {...emailForm.register('password')}
                  className={inputClass(!!emailForm.formState.errors.password)}
                />
                {emailForm.formState.errors.password && (
                  <p className="mt-1 text-xs text-rose-600 dark:text-rose-400">
                    {emailForm.formState.errors.password.message}
                  </p>
                )}
              </div>

              <div className="sm:col-span-2">
                <button
                  type="submit"
                  disabled={changeEmailMutation.isPending}
                  className="rounded-lg border border-slate-300 px-4 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50 disabled:opacity-50 dark:border-slate-600 dark:text-slate-200 dark:hover:bg-slate-800"
                >
                  {changeEmailMutation.isPending ? '发送确认信中…' : '发起换绑'}
                </button>
              </div>
            </form>
          )}
        </div>
      </section>

      {/* 2. 登录密码（已有密码改密 vs 纯 OAuth 首次设密） */}
      <section className="rounded-xl border border-slate-200 bg-white p-6 dark:border-slate-800 dark:bg-slate-900">
        <div className="flex items-center gap-2">
          <KeyRound className="h-5 w-5 text-brand-600 dark:text-brand-400" />
          <h2 className="text-base font-semibold text-slate-900 dark:text-slate-100">
            {security.hasPassword ? '修改登录密码' : '设置初始登录密码'}
          </h2>
        </div>

        {security.hasPassword ? (
          <form
            onSubmit={changePwdForm.handleSubmit((values) =>
              changePwdMutation.mutate(values),
            )}
            className="mt-4 space-y-3"
            noValidate
          >
            <div>
              <label
                htmlFor="current-password"
                className="block text-xs font-medium text-slate-600 dark:text-slate-300"
              >
                当前密码
              </label>
              <input
                id="current-password"
                type="password"
                autoComplete="current-password"
                {...changePwdForm.register('currentPassword')}
                className={inputClass(
                  !!changePwdForm.formState.errors.currentPassword,
                )}
              />
              {changePwdForm.formState.errors.currentPassword && (
                <p className="mt-1 text-xs text-rose-600 dark:text-rose-400">
                  {changePwdForm.formState.errors.currentPassword.message}
                </p>
              )}
            </div>

            <div className="grid gap-3 sm:grid-cols-2">
              <div>
                <label
                  htmlFor="new-password"
                  className="block text-xs font-medium text-slate-600 dark:text-slate-300"
                >
                  新密码（8–32 位含字母与数字）
                </label>
                <input
                  id="new-password"
                  type="password"
                  autoComplete="new-password"
                  {...changePwdForm.register('newPassword')}
                  className={inputClass(
                    !!changePwdForm.formState.errors.newPassword,
                  )}
                />
                {changePwdForm.formState.errors.newPassword && (
                  <p className="mt-1 text-xs text-rose-600 dark:text-rose-400">
                    {changePwdForm.formState.errors.newPassword.message}
                  </p>
                )}
              </div>

              <div>
                <label
                  htmlFor="confirm-new-password"
                  className="block text-xs font-medium text-slate-600 dark:text-slate-300"
                >
                  确认新密码
                </label>
                <input
                  id="confirm-new-password"
                  type="password"
                  autoComplete="new-password"
                  {...changePwdForm.register('confirmPassword')}
                  className={inputClass(
                    !!changePwdForm.formState.errors.confirmPassword,
                  )}
                />
                {changePwdForm.formState.errors.confirmPassword && (
                  <p className="mt-1 text-xs text-rose-600 dark:text-rose-400">
                    {changePwdForm.formState.errors.confirmPassword.message}
                  </p>
                )}
              </div>
            </div>

            <p className="text-xs text-slate-500 dark:text-slate-400">
              修改密码后，所有设备的登录会话都会失效，你需要使用新密码重新登录。
            </p>

            <button
              type="submit"
              disabled={changePwdMutation.isPending}
              className="rounded-lg bg-brand-600 px-4 py-2 text-sm font-medium text-white hover:bg-brand-700 disabled:opacity-50"
            >
              {changePwdMutation.isPending ? '提交中…' : '确认修改密码'}
            </button>
          </form>
        ) : (
          <form
            onSubmit={setPwdForm.handleSubmit((values) =>
              setPwdMutation.mutate(values),
            )}
            className="mt-4 space-y-3"
            noValidate
          >
            <p className="text-sm text-slate-600 dark:text-slate-300">
              你当前通过第三方 OAuth 登录且尚未设置本地密码。设置密码后即可使用账号密码登录，并允许解绑第三方账号、换绑邮箱或申请注销。
            </p>
            <div className="grid gap-3 sm:grid-cols-2">
              <div>
                <label
                  htmlFor="initial-password"
                  className="block text-xs font-medium text-slate-600 dark:text-slate-300"
                >
                  设置本地密码（8–32 位含字母与数字）
                </label>
                <input
                  id="initial-password"
                  type="password"
                  autoComplete="new-password"
                  {...setPwdForm.register('newPassword')}
                  className={inputClass(!!setPwdForm.formState.errors.newPassword)}
                />
                {setPwdForm.formState.errors.newPassword && (
                  <p className="mt-1 text-xs text-rose-600 dark:text-rose-400">
                    {setPwdForm.formState.errors.newPassword.message}
                  </p>
                )}
              </div>

              <div>
                <label
                  htmlFor="initial-password-confirm"
                  className="block text-xs font-medium text-slate-600 dark:text-slate-300"
                >
                  确认本地密码
                </label>
                <input
                  id="initial-password-confirm"
                  type="password"
                  autoComplete="new-password"
                  {...setPwdForm.register('confirmPassword')}
                  className={inputClass(
                    !!setPwdForm.formState.errors.confirmPassword,
                  )}
                />
                {setPwdForm.formState.errors.confirmPassword && (
                  <p className="mt-1 text-xs text-rose-600 dark:text-rose-400">
                    {setPwdForm.formState.errors.confirmPassword.message}
                  </p>
                )}
              </div>
            </div>

            <button
              type="submit"
              disabled={setPwdMutation.isPending}
              className="rounded-lg bg-brand-600 px-4 py-2 text-sm font-medium text-white hover:bg-brand-700 disabled:opacity-50"
            >
              {setPwdMutation.isPending ? '保存中…' : '设置初始密码'}
            </button>
          </form>
        )}
      </section>

      {/* 3. 第三方 OAuth 账号绑定 */}
      <section className="rounded-xl border border-slate-200 bg-white p-6 dark:border-slate-800 dark:bg-slate-900">
        <div className="flex items-center gap-2">
          <Link2 className="h-5 w-5 text-brand-600 dark:text-brand-400" />
          <h2 className="text-base font-semibold text-slate-900 dark:text-slate-100">
            第三方账号绑定
          </h2>
        </div>

        <div className="mt-4 flex flex-wrap items-center justify-between gap-4 rounded-lg border border-slate-200 p-4 dark:border-slate-700">
          <div className="flex items-center gap-3">
            {githubBinding?.providerAvatarUrl ? (
              <img
                src={resolveAssetUrl(githubBinding.providerAvatarUrl) ?? undefined}
                alt={githubBinding.providerUsername ?? 'GitHub'}
                className="h-9 w-9 rounded-full object-cover"
              />
            ) : (
              <div className="flex h-9 w-9 items-center justify-center rounded-full bg-slate-900 text-xs font-bold text-white dark:bg-slate-700">
                GH
              </div>
            )}
            <div>
              <div className="text-sm font-medium text-slate-900 dark:text-slate-100">
                GitHub
                {githubBinding && (
                  <span className="ml-2 rounded-full bg-emerald-50 px-2 py-0.5 text-xs font-medium text-emerald-700 dark:bg-emerald-950/60 dark:text-emerald-300">
                    已绑定
                  </span>
                )}
              </div>
              <p className="text-xs text-slate-500 dark:text-slate-400">
                {githubBinding
                  ? `${githubBinding.providerUsername ?? 'GitHub 用户'} · 绑定于 ${formatDateTime(githubBinding.boundAt)}`
                  : '绑定后可使用 GitHub 一键登录当前账号'}
              </p>
            </div>
          </div>

          {githubBinding ? (
            <div className="flex flex-col items-end gap-1">
              <button
                type="button"
                onClick={() => setUnbindOpen(true)}
                disabled={!canUnbindGithub || unbindGithubMutation.isPending}
                className="inline-flex items-center gap-1.5 rounded-lg border border-slate-300 px-3 py-1.5 text-xs font-medium text-rose-600 hover:bg-rose-50 disabled:cursor-not-allowed disabled:opacity-50 dark:border-slate-600 dark:hover:bg-rose-950/40"
              >
                <Unlink className="h-3.5 w-3.5" />
                解绑 GitHub
              </button>
              {!canUnbindGithub && (
                <span className="text-[11px] text-amber-600 dark:text-amber-400">
                  请先设置本地密码后再解绑
                </span>
              )}
            </div>
          ) : (
            <button
              type="button"
              onClick={() => bindGithubMutation.mutate()}
              disabled={bindGithubMutation.isPending}
              className="rounded-lg bg-slate-900 px-3.5 py-1.5 text-xs font-medium text-white hover:bg-slate-800 disabled:opacity-50 dark:bg-slate-700 dark:hover:bg-slate-600"
            >
              {bindGithubMutation.isPending ? '跳转中…' : '绑定 GitHub'}
            </button>
          )}
        </div>
      </section>

      <ConfirmDialog
        open={unbindOpen}
        title="解绑 GitHub 账号"
        description="解绑后将无法通过该 GitHub 账号登录当前用户，但可随时重新绑定。确定要解绑吗？"
        confirmText="确认解绑"
        danger
        loading={unbindGithubMutation.isPending}
        onConfirm={() => unbindGithubMutation.mutate()}
        onCancel={() => setUnbindOpen(false)}
      />
    </div>
  );
}
