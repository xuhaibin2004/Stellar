import { useEffect, useState } from 'react';
import { createPortal } from 'react-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  KeyRound,
  LogOut,
  ShieldAlert,
  ShieldCheck,
  X,
} from 'lucide-react';
import {
  forceLogoutAdminUser,
  getAdminUserSecurity,
  resetAdminUserTwoFactor,
  setAdminUserTwoFactorRequired,
} from '@/api/adminUser';
import { ConfirmDialog } from '@/components/common/ConfirmDialog';
import { ListSkeleton } from '@/components/common/LoadingSkeleton';
import { useAuthStore } from '@/stores/authStore';
import type { Id } from '@/types/api';
import type { AdminUserStatus } from '@/types/admin';
import { ADMIN_USER_STATUS_META } from '@/utils/adminLabels';
import { formatDateTime } from '@/utils/format';
import { cn } from '@/utils/cn';
import { toast } from 'sonner';

/** ADMIN 专属用户账号安全运维抽屉（无 PII 暴露：不显示邮箱/手机号）。 */
export function UserSecurityDrawer({
  open,
  userId,
  username,
  nickname,
  onClose,
}: {
  open: boolean;
  userId: Id | null;
  username?: string;
  nickname?: string;
  onClose: () => void;
}) {
  const queryClient = useQueryClient();
  const currentUser = useAuthStore((state) => state.user);
  const [confirmResetOpen, setConfirmResetOpen] = useState(false);
  const [confirmLogoutOpen, setConfirmLogoutOpen] = useState(false);

  const securityQuery = useQuery({
    queryKey: ['admin-user-security', userId],
    queryFn: () => getAdminUserSecurity(userId!),
    enabled: open && Boolean(userId),
  });

  useEffect(() => {
    if (!open) {
      setConfirmResetOpen(false);
      setConfirmLogoutOpen(false);
    }
  }, [open]);

  const invalidate = () => {
    if (userId) {
      void queryClient.invalidateQueries({
        queryKey: ['admin-user-security', userId],
      });
    }
  };

  const resetMutation = useMutation({
    mutationFn: () => resetAdminUserTwoFactor(userId!),
    onSuccess: (res) => {
      setConfirmResetOpen(false);
      toast.success(
        res.totpRequired
          ? '已重置两步验证；该账号仍开启强制 2FA，下次登录将重新引导绑定'
          : '已重置两步验证并清除恢复码',
      );
      invalidate();
    },
    onError: (err: Error) => toast.error(err.message || '重置 2FA 失败'),
  });

  const requiredMutation = useMutation({
    mutationFn: (required: boolean) =>
      setAdminUserTwoFactorRequired(userId!, required),
    onSuccess: (res) => {
      toast.success(
        res.totpRequired
          ? res.changed
            ? '已开启强制两步验证'
            : '当前已处于强制两步验证状态'
          : res.changed
            ? '已撤销强制两步验证'
            : '当前未开启强制两步验证',
      );
      invalidate();
    },
    onError: (err: Error) => toast.error(err.message || '更新强制 2FA 状态失败'),
  });

  const logoutMutation = useMutation({
    mutationFn: () => forceLogoutAdminUser(userId!),
    onSuccess: (res) => {
      setConfirmLogoutOpen(false);
      toast.success(`已强制全设备下线（共吊销 ${res.revokedSessions} 个会话）`);
      invalidate();
    },
    onError: (err: Error) => toast.error(err.message || '强制下线失败'),
  });

  if (!open || !userId) return null;

  const view = securityQuery.data;
  const isSelf = currentUser?.id === userId;
  const statusMeta =
    view && ADMIN_USER_STATUS_META[view.status as AdminUserStatus];

  return createPortal(
    <div
      className="fixed inset-0 z-50 flex justify-end bg-slate-900/40 backdrop-blur-xs"
      role="dialog"
      aria-modal="true"
      aria-label="账号安全运维"
      onClick={onClose}
    >
      <div
        className="flex h-full w-full max-w-md flex-col bg-white shadow-2xl dark:bg-slate-900"
        onClick={(e) => e.stopPropagation()}
      >
        <div className="flex items-center justify-between border-b border-slate-200 px-5 py-4 dark:border-slate-800">
          <div>
            <h2 className="text-base font-semibold text-slate-900 dark:text-slate-100">
              账号安全运维
            </h2>
            <p className="mt-0.5 text-xs text-slate-500 dark:text-slate-400">
              {nickname ?? '用户'}（@{username ?? userId} · #{userId}）
            </p>
          </div>
          <button
            type="button"
            onClick={onClose}
            aria-label="关闭安全抽屉"
            className="rounded-lg p-1 text-slate-400 hover:bg-slate-100 dark:hover:bg-slate-800"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        <div className="min-h-0 flex-1 space-y-5 overflow-y-auto p-5 text-sm">
          {securityQuery.isLoading ? (
            <ListSkeleton rows={4} />
          ) : securityQuery.isError || !view ? (
            <p className="text-xs text-rose-500">
              {securityQuery.error instanceof Error
                ? securityQuery.error.message
                : '加载安全视图失败'}
            </p>
          ) : (
            <>
              {isSelf && (
                <div className="rounded-lg border border-amber-200 bg-amber-50 p-3 text-xs text-amber-800 dark:border-amber-900/60 dark:bg-amber-950/40 dark:text-amber-300">
                  当前查看的是你自己的管理员账号，重置 2FA
                  与强制下线由服务端自操作守卫禁止，请在「账号安全」页面自助管理。
                </div>
              )}

              {/* 安全状态概览 */}
              <div className="grid grid-cols-2 gap-3 text-xs">
                <div className="rounded-lg bg-slate-50 p-3 dark:bg-slate-800/70">
                  <p className="text-slate-400">账号状态</p>
                  <span
                    className={cn(
                      'mt-1 inline-flex rounded-full px-2 py-0.5 text-[11px] font-medium',
                      statusMeta?.badgeClass ??
                        'bg-slate-100 text-slate-700 dark:bg-slate-800',
                    )}
                  >
                    {statusMeta?.label ?? view.status}
                  </span>
                </div>
                <div className="rounded-lg bg-slate-50 p-3 dark:bg-slate-800/70">
                  <p className="text-slate-400">邮箱验证状态</p>
                  <p className="mt-1 font-semibold text-slate-900 dark:text-slate-100">
                    {view.emailVerified ? '已验证' : '未验证'}
                  </p>
                </div>
                <div className="rounded-lg bg-slate-50 p-3 dark:bg-slate-800/70">
                  <p className="text-slate-400">两步验证（TOTP）</p>
                  <p className="mt-1 font-semibold text-slate-900 dark:text-slate-100">
                    {view.totpEnabled ? '已启用' : '未启用'}
                  </p>
                  {view.totpEnabledAt && (
                    <p className="mt-0.5 text-[11px] text-slate-400">
                      {formatDateTime(view.totpEnabledAt)}
                    </p>
                  )}
                </div>
                <div className="rounded-lg bg-slate-50 p-3 dark:bg-slate-800/70">
                  <p className="text-slate-400">剩余未使用恢复码</p>
                  <p className="mt-1 font-semibold text-slate-900 dark:text-slate-100">
                    {view.unusedRecoveryCodes} 个
                  </p>
                </div>
                <div className="rounded-lg bg-slate-50 p-3 dark:bg-slate-800/70">
                  <p className="text-slate-400">强制两步验证策略</p>
                  <p className="mt-1 font-semibold text-slate-900 dark:text-slate-100">
                    {view.totpRequired ? '已开启强制' : '未强制'}
                  </p>
                </div>
                <div className="rounded-lg bg-slate-50 p-3 dark:bg-slate-800/70">
                  <p className="text-slate-400">活跃刷新会话</p>
                  <p className="mt-1 font-semibold text-slate-900 dark:text-slate-100">
                    {view.activeSessions} 台设备
                  </p>
                </div>
              </div>

              {/* 运维操作区 */}
              <div className="space-y-3 border-t border-slate-200 pt-4 dark:border-slate-800">
                <h3 className="text-xs font-semibold text-slate-500">
                  安全干预操作
                </h3>

                <div className="flex items-center justify-between gap-3 rounded-xl border border-slate-200 p-3.5 dark:border-slate-800">
                  <div>
                    <p className="flex items-center gap-1.5 text-sm font-medium text-slate-900 dark:text-slate-100">
                      <ShieldCheck className="h-4 w-4 text-brand-600 dark:text-brand-400" />
                      强制两步验证开关
                    </p>
                    <p className="mt-0.5 text-xs text-slate-500 dark:text-slate-400">
                      开启后，未绑定 2FA 的用户下次登录须先完成绑定闭环。
                    </p>
                  </div>
                  <button
                    type="button"
                    disabled={requiredMutation.isPending}
                    onClick={() => requiredMutation.mutate(!view.totpRequired)}
                    className={cn(
                      'shrink-0 rounded-lg px-3 py-1.5 text-xs font-medium text-white transition disabled:opacity-50',
                      view.totpRequired
                        ? 'bg-slate-600 hover:bg-slate-700'
                        : 'bg-brand-600 hover:bg-brand-700',
                    )}
                  >
                    {view.totpRequired ? '撤销强制 2FA' : '开启强制 2FA'}
                  </button>
                </div>

                <div className="flex items-center justify-between gap-3 rounded-xl border border-slate-200 p-3.5 dark:border-slate-800">
                  <div>
                    <p className="flex items-center gap-1.5 text-sm font-medium text-slate-900 dark:text-slate-100">
                      <KeyRound className="h-4 w-4 text-amber-600 dark:text-amber-400" />
                      重置两步验证
                    </p>
                    <p className="mt-0.5 text-xs text-slate-500 dark:text-slate-400">
                      清空密钥与全部恢复码（保留强制标记）。用户丢失验证器时使用。
                    </p>
                  </div>
                  <button
                    type="button"
                    disabled={isSelf || !view.totpEnabled || resetMutation.isPending}
                    onClick={() => setConfirmResetOpen(true)}
                    className="shrink-0 rounded-lg border border-amber-300 px-3 py-1.5 text-xs font-medium text-amber-700 hover:bg-amber-50 disabled:cursor-not-allowed disabled:opacity-40 dark:border-amber-800 dark:text-amber-300 dark:hover:bg-amber-950/40"
                  >
                    重置 2FA
                  </button>
                </div>

                <div className="flex items-center justify-between gap-3 rounded-xl border border-rose-200 bg-rose-50/40 p-3.5 dark:border-rose-900/50 dark:bg-rose-950/20">
                  <div>
                    <p className="flex items-center gap-1.5 text-sm font-medium text-rose-900 dark:text-rose-200">
                      <LogOut className="h-4 w-4 text-rose-600" />
                      全设备强制下线
                    </p>
                    <p className="mt-0.5 text-xs text-rose-700/80 dark:text-rose-300/80">
                      吊销所有 Refresh Token 并通知在线端断开 SSE。
                    </p>
                  </div>
                  <button
                    type="button"
                    disabled={isSelf || logoutMutation.isPending}
                    onClick={() => setConfirmLogoutOpen(true)}
                    className="shrink-0 rounded-lg bg-rose-600 px-3 py-1.5 text-xs font-medium text-white hover:bg-rose-700 disabled:cursor-not-allowed disabled:opacity-40"
                  >
                    强制下线
                  </button>
                </div>
              </div>
            </>
          )}
        </div>
      </div>

      <ConfirmDialog
        open={confirmResetOpen}
        title="确认重置该用户的两步验证"
        description={
          <div className="space-y-1.5">
            <p>重置后将清空 TOTP 密钥并作废所有剩余恢复码。</p>
            <p className="flex items-center gap-1 text-xs text-amber-700 dark:text-amber-300">
              <ShieldAlert className="h-3.5 w-3.5" />
              注意：重置不会清除「强制 2FA」标记，若已开启强制，其下次登录需重新绑定。
            </p>
          </div>
        }
        danger
        confirmText="确认重置"
        loading={resetMutation.isPending}
        onConfirm={() => resetMutation.mutate()}
        onCancel={() => setConfirmResetOpen(false)}
      />

      <ConfirmDialog
        open={confirmLogoutOpen}
        title="确认强制该用户全设备下线"
        description="将立即吊销该用户所有活跃刷新令牌并发送下线通知邮件。"
        danger
        confirmText="确认强退"
        loading={logoutMutation.isPending}
        onConfirm={() => logoutMutation.mutate()}
        onCancel={() => setConfirmLogoutOpen(false)}
      />
    </div>,
    document.body,
  );
}
