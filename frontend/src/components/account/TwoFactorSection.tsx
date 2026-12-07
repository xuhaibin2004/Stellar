import { useState } from 'react';
import { createPortal } from 'react-dom';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { QRCodeSVG } from 'qrcode.react';
import {
  AlertTriangle,
  KeyRound,
  RefreshCw,
  ShieldCheck,
  ShieldOff,
  X,
} from 'lucide-react';
import {
  disableTwoFactor,
  enableTwoFactor,
  regenerateRecoveryCodes,
  setupTwoFactor,
} from '@/api/account';
import { RecoveryCodesModal } from '@/components/account/RecoveryCodesModal';
import type {
  AccountSecurityResponse,
  TwoFactorSetupResponse,
} from '@/types/account';
import { type ApiError, ErrorCode } from '@/types/api';
import { formatDateTime } from '@/utils/format';
import { toast } from 'sonner';

type SensitiveAction = 'regenerate' | 'disable' | null;

/** 两步验证（2FA）管理分区：启用、恢复码重生成、关闭（含强制 2FA 拦截）。 */
export function TwoFactorSection({
  security,
  onGoVerifyEmail,
  onGoSetPassword,
}: {
  security: AccountSecurityResponse;
  onGoVerifyEmail: () => void;
  onGoSetPassword: () => void;
}) {
  const queryClient = useQueryClient();
  const [setupData, setSetupData] = useState<TwoFactorSetupResponse | null>(null);
  const [enableCode, setEnableCode] = useState('');
  const [needEmailVerify, setNeedEmailVerify] = useState(false);

  const [modalCodes, setModalCodes] = useState<string[] | null>(null);
  const [sensitiveAction, setSensitiveAction] = useState<SensitiveAction>(null);
  const [password, setPassword] = useState('');
  const [verifyCode, setVerifyCode] = useState('');
  const [enforcedError, setEnforcedError] = useState<string | null>(null);

  const resetSensitiveModal = () => {
    setSensitiveAction(null);
    setPassword('');
    setVerifyCode('');
    setEnforcedError(null);
  };

  const setupMutation = useMutation({
    mutationFn: setupTwoFactor,
    onSuccess: (res) => {
      setNeedEmailVerify(false);
      setSetupData(res);
      setEnableCode('');
    },
    onError: (error: ApiError) => {
      if (error.code === ErrorCode.EMAIL_NOT_VERIFIED) {
        setNeedEmailVerify(true);
      }
    },
  });

  const enableMutation = useMutation({
    mutationFn: (code: string) => enableTwoFactor(code),
    onSuccess: (res) => {
      setSetupData(null);
      setEnableCode('');
      setModalCodes(res.recoveryCodes);
      void queryClient.invalidateQueries({ queryKey: ['account-security'] });
    },
  });

  const disableMutation = useMutation({
    mutationFn: disableTwoFactor,
    onSuccess: () => {
      resetSensitiveModal();
      toast.success('已关闭两步验证');
      void queryClient.invalidateQueries({ queryKey: ['account-security'] });
    },
    onError: (error: ApiError) => {
      if (error.code === ErrorCode.TWO_FACTOR_ENFORCED) {
        setEnforcedError(
          '当前账号已被管理员启用强制两步验证，不能自行关闭两步验证。',
        );
      }
    },
  });

  const regenerateMutation = useMutation({
    mutationFn: regenerateRecoveryCodes,
    onSuccess: (res) => {
      resetSensitiveModal();
      setModalCodes(res.recoveryCodes);
      void queryClient.invalidateQueries({ queryKey: ['account-security'] });
    },
  });

  const isSensitivePending =
    disableMutation.isPending || regenerateMutation.isPending;

  const handleSensitiveSubmit = () => {
    if (!sensitiveAction) return;
    setEnforcedError(null);
    const payload = { password, code: verifyCode.trim() };
    if (sensitiveAction === 'disable') {
      disableMutation.mutate(payload);
    } else {
      regenerateMutation.mutate(payload);
    }
  };

  return (
    <div className="space-y-6">
      <section className="rounded-xl border border-slate-200 bg-white p-6 dark:border-slate-800 dark:bg-slate-900">
        <div className="flex flex-wrap items-start justify-between gap-3">
          <div className="flex items-center gap-2">
            <ShieldCheck className="h-5 w-5 text-brand-600 dark:text-brand-400" />
            <div>
              <h2 className="text-base font-semibold text-slate-900 dark:text-slate-100">
                两步验证（TOTP）
              </h2>
              <p className="mt-0.5 text-xs text-slate-500 dark:text-slate-400">
                开启后登录需额外验证 6 位动态码，显著提高账号安全性。
              </p>
            </div>
          </div>

          <span
            className={
              security.twoFactorEnabled
                ? 'rounded-full bg-emerald-50 px-2.5 py-0.5 text-xs font-medium text-emerald-700 dark:bg-emerald-950/60 dark:text-emerald-300'
                : 'rounded-full bg-slate-100 px-2.5 py-0.5 text-xs font-medium text-slate-600 dark:bg-slate-800 dark:text-slate-300'
            }
          >
            {security.twoFactorEnabled ? '已启用' : '未启用'}
          </span>
        </div>

        {!security.twoFactorEnabled ? (
          <div className="mt-5 space-y-4">
            {needEmailVerify && (
              <div
                role="alert"
                className="flex flex-wrap items-center justify-between gap-3 rounded-lg border border-amber-200 bg-amber-50 p-3.5 text-sm text-amber-800 dark:border-amber-900/50 dark:bg-amber-950/30 dark:text-amber-300"
              >
                <span>启用两步验证前需要先验证绑定邮箱。</span>
                <button
                  type="button"
                  onClick={onGoVerifyEmail}
                  className="rounded-lg bg-amber-600 px-3 py-1 text-xs font-medium text-white hover:bg-amber-700"
                >
                  去验证邮箱
                </button>
              </div>
            )}

            {!setupData ? (
              <button
                type="button"
                onClick={() => setupMutation.mutate()}
                disabled={setupMutation.isPending}
                className="rounded-lg bg-brand-600 px-4 py-2 text-sm font-medium text-white hover:bg-brand-700 disabled:opacity-50"
              >
                {setupMutation.isPending ? '生成密钥中…' : '启用两步验证'}
              </button>
            ) : (
              <div className="rounded-xl border border-slate-200 bg-slate-50/70 p-5 dark:border-slate-700 dark:bg-slate-800/40">
                <p className="text-sm text-slate-700 dark:text-slate-200">
                  请使用验证器 App（如 Google Authenticator、1Password）扫描下方二维码，然后输入 6 位动态码完成启用：
                </p>

                <div className="mt-4 flex justify-center rounded-lg bg-white p-4">
                  <QRCodeSVG value={setupData.otpauthUri} size={172} level="M" />
                </div>

                <div className="mt-4">
                  <p className="text-xs text-slate-500 dark:text-slate-400">
                    无法扫码？手动输入 Base32 密钥：
                  </p>
                  <code className="mt-1 block break-all rounded-lg bg-white px-3 py-2 font-mono text-xs text-slate-800 select-all dark:bg-slate-900 dark:text-slate-200">
                    {setupData.secret}
                  </code>
                </div>

                <div className="mt-4">
                  <label
                    htmlFor="twofa-enable-code"
                    className="block text-xs font-medium text-slate-700 dark:text-slate-200"
                  >
                    输入 6 位动态验证码
                  </label>
                  <input
                    id="twofa-enable-code"
                    type="text"
                    inputMode="numeric"
                    maxLength={6}
                    value={enableCode}
                    onChange={(e) => setEnableCode(e.target.value.replace(/\D/g, ''))}
                    placeholder="123456"
                    className="mt-1.5 w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-center font-mono text-lg tracking-widest outline-none focus:border-brand-500 dark:border-slate-600 dark:bg-slate-900"
                  />
                </div>

                <div className="mt-4 flex gap-2">
                  <button
                    type="button"
                    onClick={() => enableMutation.mutate(enableCode)}
                    disabled={enableMutation.isPending || enableCode.length !== 6}
                    className="rounded-lg bg-brand-600 px-4 py-2 text-sm font-medium text-white hover:bg-brand-700 disabled:opacity-50"
                  >
                    {enableMutation.isPending ? '验证中…' : '验证并启用'}
                  </button>
                  <button
                    type="button"
                    onClick={() => {
                      setSetupData(null);
                      setEnableCode('');
                    }}
                    className="rounded-lg border border-slate-300 px-4 py-2 text-sm text-slate-600 hover:bg-slate-100 dark:border-slate-600 dark:text-slate-300 dark:hover:bg-slate-800"
                  >
                    取消
                  </button>
                </div>
              </div>
            )}
          </div>
        ) : (
          <div className="mt-5 space-y-4">
            <div className="grid gap-3 sm:grid-cols-2">
              <div className="rounded-lg bg-slate-50 p-3.5 dark:bg-slate-800/70">
                <div className="text-xs text-slate-500 dark:text-slate-400">
                  启用时间
                </div>
                <div className="mt-1 text-sm font-medium text-slate-900 dark:text-slate-100">
                  {formatDateTime(security.twoFactorEnabledAt)}
                </div>
              </div>

              <div className="rounded-lg bg-slate-50 p-3.5 dark:bg-slate-800/70">
                <div className="text-xs text-slate-500 dark:text-slate-400">
                  剩余未使用恢复码
                </div>
                <div className="mt-1 flex items-center gap-2 text-sm font-semibold text-slate-900 dark:text-slate-100">
                  <KeyRound className="h-4 w-4 text-brand-600 dark:text-brand-400" />
                  <span>{security.recoveryCodesRemaining} 个</span>
                  {security.recoveryCodesRemaining <= 3 && (
                    <span className="rounded-full bg-amber-100 px-2 py-0.5 text-[11px] font-medium text-amber-800 dark:bg-amber-950/60 dark:text-amber-300">
                      余量偏少，建议重新生成
                    </span>
                  )}
                </div>
              </div>
            </div>

            {!security.hasPassword && (
              <div className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-amber-200 bg-amber-50 p-3 text-xs text-amber-800 dark:border-amber-900/50 dark:bg-amber-950/30 dark:text-amber-300">
                <span>管理恢复码或关闭两步验证需要核验当前登录密码，请先设置本地密码。</span>
                <button
                  type="button"
                  onClick={onGoSetPassword}
                  className="rounded bg-amber-600 px-2.5 py-1 text-xs font-medium text-white hover:bg-amber-700"
                >
                  去设置密码
                </button>
              </div>
            )}

            <div className="flex flex-wrap gap-2">
              <button
                type="button"
                disabled={!security.hasPassword}
                onClick={() => {
                  resetSensitiveModal();
                  setSensitiveAction('regenerate');
                }}
                className="inline-flex items-center gap-1.5 rounded-lg border border-slate-300 px-3.5 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50 disabled:cursor-not-allowed disabled:opacity-50 dark:border-slate-600 dark:text-slate-200 dark:hover:bg-slate-800"
              >
                <RefreshCw className="h-4 w-4" />
                重新生成恢复码
              </button>

              <button
                type="button"
                disabled={!security.hasPassword}
                onClick={() => {
                  resetSensitiveModal();
                  setSensitiveAction('disable');
                }}
                className="inline-flex items-center gap-1.5 rounded-lg border border-rose-200 px-3.5 py-2 text-sm font-medium text-rose-600 hover:bg-rose-50 disabled:cursor-not-allowed disabled:opacity-50 dark:border-rose-900/60 dark:text-rose-400 dark:hover:bg-rose-950/40"
              >
                <ShieldOff className="h-4 w-4" />
                关闭两步验证
              </button>
            </div>
          </div>
        )}
      </section>

      {modalCodes && (
        <RecoveryCodesModal
          codes={modalCodes}
          title="请妥善保存两步验证恢复码"
          confirmLabel="我已安全保存，关闭"
          onDone={() => setModalCodes(null)}
        />
      )}

      {sensitiveAction &&
        createPortal(
          <div
            className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/50 p-4 backdrop-blur-xs"
            role="dialog"
            aria-modal="true"
            aria-labelledby="twofa-sensitive-title"
            onClick={() => !isSensitivePending && resetSensitiveModal()}
          >
            <div
              className="w-full max-w-md rounded-xl border border-slate-200 bg-white p-6 shadow-xl dark:border-slate-700 dark:bg-slate-900"
              onClick={(e) => e.stopPropagation()}
            >
              <div className="flex items-start justify-between gap-4">
                <h3
                  id="twofa-sensitive-title"
                  className="text-base font-semibold text-slate-900 dark:text-slate-100"
                >
                  {sensitiveAction === 'disable'
                    ? '关闭两步验证'
                    : '重新生成恢复码'}
                </h3>
                <button
                  type="button"
                  onClick={resetSensitiveModal}
                  disabled={isSensitivePending}
                  aria-label="关闭"
                  className="rounded-lg p-1 text-slate-400 hover:bg-slate-100 dark:hover:bg-slate-800"
                >
                  <X className="h-4 w-4" />
                </button>
              </div>

              <p className="mt-2 text-sm text-slate-600 dark:text-slate-300">
                {sensitiveAction === 'disable'
                  ? '关闭两步验证将同时清除全部现有恢复码。请验证当前密码与 6 位动态码或恢复码。'
                  : '重新生成后，之前未使用过的旧恢复码将立即全部失效。'}
              </p>

              {enforcedError && (
                <div
                  role="alert"
                  className="mt-3 flex items-start gap-2 rounded-lg border border-rose-200 bg-rose-50 p-3 text-xs text-rose-700 dark:border-rose-900/50 dark:bg-rose-950/40 dark:text-rose-300"
                >
                  <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0" />
                  <span>{enforcedError}</span>
                </div>
              )}

              <div className="mt-4 space-y-3">
                <div>
                  <label
                    htmlFor="sensitive-password"
                    className="block text-xs font-medium text-slate-700 dark:text-slate-200"
                  >
                    当前密码
                  </label>
                  <input
                    id="sensitive-password"
                    type="password"
                    value={password}
                    onChange={(e) => setPassword(e.target.value)}
                    placeholder="请输入当前密码"
                    className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm outline-none focus:border-brand-500 dark:border-slate-600 dark:bg-slate-800"
                  />
                </div>

                <div>
                  <label
                    htmlFor="sensitive-code"
                    className="block text-xs font-medium text-slate-700 dark:text-slate-200"
                  >
                    6 位动态码或恢复码
                  </label>
                  <input
                    id="sensitive-code"
                    type="text"
                    value={verifyCode}
                    onChange={(e) => setVerifyCode(e.target.value)}
                    placeholder="6 位数字或 XXXX-XXXX-XXXX-XXXX"
                    className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 font-mono text-sm outline-none focus:border-brand-500 dark:border-slate-600 dark:bg-slate-800"
                  />
                </div>
              </div>

              <div className="mt-6 flex justify-end gap-3">
                <button
                  type="button"
                  onClick={resetSensitiveModal}
                  disabled={isSensitivePending}
                  className="rounded-lg border border-slate-300 px-4 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50 dark:border-slate-600 dark:text-slate-200 dark:hover:bg-slate-800"
                >
                  取消
                </button>
                <button
                  type="button"
                  onClick={handleSensitiveSubmit}
                  disabled={
                    isSensitivePending ||
                    !password ||
                    verifyCode.trim().length === 0
                  }
                  className={
                    sensitiveAction === 'disable'
                      ? 'rounded-lg bg-rose-600 px-4 py-2 text-sm font-medium text-white hover:bg-rose-700 disabled:opacity-50'
                      : 'rounded-lg bg-brand-600 px-4 py-2 text-sm font-medium text-white hover:bg-brand-700 disabled:opacity-50'
                  }
                >
                  {isSensitivePending
                    ? '提交中…'
                    : sensitiveAction === 'disable'
                      ? '确认关闭'
                      : '确认重新生成'}
                </button>
              </div>
            </div>
          </div>,
          document.body,
        )}
    </div>
  );
}
