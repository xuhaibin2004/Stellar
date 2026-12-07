import { useEffect, useState } from 'react';
import { createPortal } from 'react-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Award, CheckCircle2, Search, Trash2, X } from 'lucide-react';
import {
  grantAdminUserBadge,
  listAdminBadges,
  revokeAdminUserBadge,
} from '@/api/adminOps';
import { listBadges } from '@/api/growth';
import { ConfirmDialog } from '@/components/common/ConfirmDialog';
import { ListSkeleton } from '@/components/common/LoadingSkeleton';
import type { Id } from '@/types/api';
import { cn } from '@/utils/cn';
import { toast } from 'sonner';

export interface BadgeTargetUser {
  id: Id;
  username?: string;
  nickname?: string;
}

/** 管理员手动授予 / 撤销用户徽章共用弹窗（仅 ADMIN）。 */
export function UserBadgeModal({
  open,
  initialUser,
  onClose,
}: {
  open: boolean;
  initialUser?: BadgeTargetUser | null;
  onClose: () => void;
}) {
  const queryClient = useQueryClient();

  const [userIdInput, setUserIdInput] = useState('');
  const [activeUserId, setActiveUserId] = useState('');
  const [selectedCode, setSelectedCode] = useState('');
  const [grantReason, setGrantReason] = useState('');
  const [revokeReason, setRevokeReason] = useState('');
  const [formError, setFormError] = useState('');
  const [revokeConfirmCode, setRevokeConfirmCode] = useState<string | null>(
    null,
  );

  useEffect(() => {
    if (!open) return;
    const presetId = initialUser?.id ? String(initialUser.id) : '';
    setUserIdInput(presetId);
    setActiveUserId(presetId);
    setSelectedCode('');
    setGrantReason('');
    setRevokeReason('');
    setFormError('');
    setRevokeConfirmCode(null);
  }, [open, initialUser]);

  const definitionsQuery = useQuery({
    queryKey: ['admin-badges'],
    queryFn: listAdminBadges,
    enabled: open,
  });

  const userBadgesQuery = useQuery({
    queryKey: ['user-badges', activeUserId],
    queryFn: () => listBadges(activeUserId),
    enabled: open && /^\d+$/.test(activeUserId),
    retry: false,
  });

  const allBadges = definitionsQuery.data ?? [];
  const activeBadges = allBadges.filter((b) => b.isActive);
  const ownedBadges = (userBadgesQuery.data ?? []).filter((b) => b.earned);
  const ownedCodeSet = new Set(ownedBadges.map((b) => b.code));

  useEffect(() => {
    if (!selectedCode && activeBadges.length > 0) {
      setSelectedCode(activeBadges[0].code);
    }
  }, [activeBadges, selectedCode]);

  const invalidateAfterMutation = (targetId: string) => {
    void queryClient.invalidateQueries({ queryKey: ['admin-badges'] });
    void queryClient.invalidateQueries({ queryKey: ['user-badges', targetId] });
    void queryClient.invalidateQueries({ queryKey: ['badges'] });
  };

  const grantMutation = useMutation({
    mutationFn: ({
      userId,
      badgeCode,
      reason,
    }: {
      userId: string;
      badgeCode: string;
      reason?: string;
    }) =>
      grantAdminUserBadge(userId, {
        badgeCode,
        reason: reason?.trim() || null,
      }),
    onSuccess: (granted, vars) => {
      if (granted) {
        toast.success(`已向用户 #${vars.userId} 授予徽章 ${vars.badgeCode}`);
      } else {
        toast.info(`用户 #${vars.userId} 已持有徽章 ${vars.badgeCode}（未重复发放）`);
      }
      setGrantReason('');
      setFormError('');
      invalidateAfterMutation(vars.userId);
    },
    onError: (err: Error) => setFormError(err.message || '授予徽章失败'),
  });

  const revokeMutation = useMutation({
    mutationFn: ({
      userId,
      badgeCode,
      reason,
    }: {
      userId: string;
      badgeCode: string;
      reason?: string;
    }) => revokeAdminUserBadge(userId, badgeCode, reason),
    onSuccess: (_, vars) => {
      toast.success(`已撤销用户 #${vars.userId} 的徽章 ${vars.badgeCode}`);
      setRevokeConfirmCode(null);
      setRevokeReason('');
      setFormError('');
      invalidateAfterMutation(vars.userId);
    },
    onError: (err: Error) => {
      setRevokeConfirmCode(null);
      setFormError(err.message || '撤销徽章失败');
    },
  });

  if (!open) return null;

  const targetUserId = (initialUser?.id ?? userIdInput).trim();
  const isTargetValid = /^\d+$/.test(targetUserId) && Number(targetUserId) > 0;
  const busy = grantMutation.isPending || revokeMutation.isPending;

  const handleLoadUser = () => {
    const trimmed = userIdInput.trim();
    if (!/^\d+$/.test(trimmed) || Number(trimmed) <= 0) {
      setFormError('请输入合法的正整数用户 ID');
      return;
    }
    setFormError('');
    setActiveUserId(trimmed);
  };

  const handleGrantSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    if (!isTargetValid) {
      setFormError('请填写合法的目标用户 ID（正整数）');
      return;
    }
    if (!selectedCode) {
      setFormError('请选择要授予的启用徽章');
      return;
    }
    if (grantReason.trim().length > 255) {
      setFormError('授予原因不能超过 255 个字符');
      return;
    }
    setFormError('');
    grantMutation.mutate({
      userId: targetUserId,
      badgeCode: selectedCode,
      reason: grantReason,
    });
  };

  return (
    <>
      {createPortal(
        <div
          className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/50 p-4 backdrop-blur-xs"
          role="dialog"
          aria-modal="true"
          aria-label="人工授予与撤销徽章"
          onClick={() => !busy && onClose()}
        >
          <div
            className="flex max-h-[90vh] w-full max-w-lg flex-col rounded-xl border border-slate-200 bg-white shadow-xl dark:border-slate-700 dark:bg-slate-900"
            onClick={(e) => e.stopPropagation()}
          >
            <div className="flex items-start justify-between gap-3 border-b border-slate-200 px-6 py-4 dark:border-slate-800">
              <div>
                <h2 className="flex items-center gap-2 text-base font-semibold text-slate-900 dark:text-slate-100">
                  <Award className="h-4 w-4 text-amber-500" />
                  人工授予 / 撤销徽章
                </h2>
                <p className="mt-0.5 text-xs text-slate-500 dark:text-slate-400">
                  {initialUser
                    ? `目标用户：${initialUser.nickname ?? '用户'}（@${initialUser.username ?? initialUser.id} · #${initialUser.id}）`
                    : '输入用户 ID 查询持有状态，并执行手动授予或撤销（停用徽章不可新授予）。'}
                </p>
              </div>
              <button
                type="button"
                onClick={onClose}
                disabled={busy}
                aria-label="关闭徽章弹窗"
                className="rounded-lg p-1 text-slate-400 hover:bg-slate-100 dark:hover:bg-slate-800"
              >
                <X className="h-4 w-4" />
              </button>
            </div>

            <div className="min-h-0 flex-1 space-y-5 overflow-y-auto px-6 py-5 text-sm">
              {/* 用户 ID 输入区（从徽章管理页面打开时展示） */}
              {!initialUser && (
                <div className="space-y-1.5">
                  <label
                    htmlFor="badge-target-user-id"
                    className="block text-xs font-medium text-slate-600 dark:text-slate-300"
                  >
                    目标用户 ID
                  </label>
                  <div className="flex gap-2">
                    <input
                      id="badge-target-user-id"
                      type="text"
                      value={userIdInput}
                      onChange={(e) => setUserIdInput(e.target.value)}
                      placeholder="输入用户 ID，如 1001"
                      className="min-w-0 flex-1 rounded-lg border border-slate-300 bg-white px-3 py-2 font-mono text-sm outline-none focus:border-brand-500 dark:border-slate-700 dark:bg-slate-800"
                    />
                    <button
                      type="button"
                      onClick={handleLoadUser}
                      className="inline-flex items-center gap-1 rounded-lg border border-slate-300 px-3 py-2 text-xs font-medium text-slate-700 hover:bg-slate-50 dark:border-slate-700 dark:text-slate-200 dark:hover:bg-slate-800"
                    >
                      <Search className="h-3.5 w-3.5" />
                      查询持有状态
                    </button>
                  </div>
                </div>
              )}

              {/* 手动授予表单 */}
              <form
                onSubmit={handleGrantSubmit}
                className="space-y-3 rounded-xl border border-slate-200 bg-slate-50/70 p-4 dark:border-slate-800 dark:bg-slate-800/30"
              >
                <h3 className="text-xs font-semibold tracking-wide text-slate-700 uppercase dark:text-slate-200">
                  授予启用徽章
                </h3>

                <div>
                  <label
                    htmlFor="badge-grant-select"
                    className="mb-1 block text-xs font-medium text-slate-600 dark:text-slate-300"
                  >
                    选择徽章（仅显示启用态）
                  </label>
                  <select
                    id="badge-grant-select"
                    value={selectedCode}
                    onChange={(e) => setSelectedCode(e.target.value)}
                    disabled={definitionsQuery.isLoading || activeBadges.length === 0}
                    className="w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm dark:border-slate-700 dark:bg-slate-800"
                  >
                    {activeBadges.length === 0 ? (
                      <option value="">暂无可用启用徽章</option>
                    ) : (
                      activeBadges.map((b) => (
                        <option key={b.id} value={b.code}>
                          {b.icon} {b.name}（{b.code}）
                          {ownedCodeSet.has(b.code) ? ' [已持有]' : ''}
                        </option>
                      ))
                    )}
                  </select>
                </div>

                <div>
                  <label
                    htmlFor="badge-grant-reason"
                    className="mb-1 block text-xs font-medium text-slate-600 dark:text-slate-300"
                  >
                    授予原因（选填，写入治理审计，≤255 字符）
                  </label>
                  <input
                    id="badge-grant-reason"
                    type="text"
                    value={grantReason}
                    onChange={(e) => setGrantReason(e.target.value)}
                    maxLength={255}
                    placeholder="如：开源竞赛获奖发放"
                    className="w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm outline-none focus:border-brand-500 dark:border-slate-700 dark:bg-slate-800"
                  />
                </div>

                <div className="flex justify-end">
                  <button
                    type="submit"
                    disabled={busy || activeBadges.length === 0}
                    className="inline-flex items-center gap-1.5 rounded-lg bg-brand-600 px-3.5 py-2 text-xs font-medium text-white hover:bg-brand-700 disabled:opacity-50"
                  >
                    <CheckCircle2 className="h-3.5 w-3.5" />
                    {grantMutation.isPending ? '授予中…' : '确认授予'}
                  </button>
                </div>
              </form>

              {/* 已持有徽章及撤销区 */}
              <div className="space-y-2.5">
                <div className="flex items-center justify-between gap-2">
                  <h3 className="text-xs font-semibold tracking-wide text-slate-700 uppercase dark:text-slate-200">
                    当前持有徽章
                  </h3>
                  {activeUserId && (
                    <span className="font-mono text-[11px] text-slate-400">
                      用户 #{activeUserId}
                    </span>
                  )}
                </div>

                <div>
                  <label
                    htmlFor="badge-revoke-reason"
                    className="mb-1 block text-xs text-slate-500 dark:text-slate-400"
                  >
                    撤销原因（选填，点击右侧撤销时一并提交）
                  </label>
                  <input
                    id="badge-revoke-reason"
                    type="text"
                    value={revokeReason}
                    onChange={(e) => setRevokeReason(e.target.value)}
                    maxLength={255}
                    placeholder="如：误颁收回 / 违规取消"
                    className="w-full rounded-lg border border-slate-300 bg-white px-3 py-1.5 text-xs outline-none focus:border-brand-500 dark:border-slate-700 dark:bg-slate-800"
                  />
                </div>

                {!activeUserId ? (
                  <p className="rounded-lg border border-dashed border-slate-200 px-3 py-4 text-center text-xs text-slate-400 dark:border-slate-800">
                    请输入用户 ID 并点击「查询持有状态」查看已获得徽章。
                  </p>
                ) : userBadgesQuery.isLoading ? (
                  <ListSkeleton rows={2} />
                ) : userBadgesQuery.isError ? (
                  <div className="space-y-2 rounded-lg border border-amber-200 bg-amber-50 p-3 text-xs text-amber-800 dark:border-amber-900/50 dark:bg-amber-950/30 dark:text-amber-300">
                    <p>
                      无法直接读取该用户徽章墙（用户不存在或触发隐私限制）。如已知其持有编码，仍可直接手动撤销选中徽章：
                    </p>
                    <button
                      type="button"
                      disabled={!selectedCode || busy}
                      onClick={() =>
                        selectedCode && setRevokeConfirmCode(selectedCode)
                      }
                      className="inline-flex items-center gap-1 rounded-md border border-rose-300 bg-white px-2.5 py-1 font-medium text-rose-600 hover:bg-rose-50 disabled:opacity-50 dark:border-rose-800 dark:bg-slate-900 dark:text-rose-400"
                    >
                      <Trash2 className="h-3 w-3" />
                      撤销所选编码（{selectedCode || '未选'}）
                    </button>
                  </div>
                ) : ownedBadges.length === 0 ? (
                  <p className="rounded-lg border border-dashed border-slate-200 px-3 py-4 text-center text-xs text-slate-400 dark:border-slate-800">
                    该用户当前尚未获得任何徽章。
                  </p>
                ) : (
                  <ul className="divide-y divide-slate-100 rounded-xl border border-slate-200 dark:divide-slate-800 dark:border-slate-800">
                    {ownedBadges.map((b) => (
                      <li
                        key={b.code}
                        className="flex items-center justify-between gap-2 px-3 py-2.5"
                      >
                        <div className="flex min-w-0 items-center gap-2.5">
                          <span
                            className="flex h-8 w-8 shrink-0 items-center justify-center rounded-lg bg-amber-50 text-base dark:bg-amber-950/50"
                            aria-hidden="true"
                          >
                            {b.icon}
                          </span>
                          <div className="min-w-0">
                            <div className="flex items-center gap-1.5">
                              <span className="truncate text-xs font-semibold text-slate-900 dark:text-slate-100">
                                {b.name}
                              </span>
                              <span className="font-mono text-[11px] text-slate-400">
                                {b.code}
                              </span>
                            </div>
                            <p className="truncate text-[11px] text-slate-500">
                              {b.description}
                            </p>
                          </div>
                        </div>

                        <button
                          type="button"
                          disabled={busy}
                          onClick={() => setRevokeConfirmCode(b.code)}
                          className={cn(
                            'inline-flex shrink-0 items-center gap-1 rounded-lg border border-rose-200 px-2.5 py-1 text-xs font-medium text-rose-600 hover:bg-rose-50 disabled:opacity-50 dark:border-rose-900/50 dark:text-rose-400',
                          )}
                        >
                          <Trash2 className="h-3 w-3" />
                          撤销
                        </button>
                      </li>
                    ))}
                  </ul>
                )}
              </div>

              {formError && (
                <p className="text-xs text-rose-600 dark:text-rose-400">
                  {formError}
                </p>
              )}
            </div>
          </div>
        </div>,
        document.body,
      )}

      <ConfirmDialog
        open={Boolean(revokeConfirmCode)}
        danger
        title={`确认撤销徽章「${revokeConfirmCode ?? ''}」`}
        description="撤销后该徽章会立即从用户徽章墙消失，后续可再次手动授予。"
        confirmText="确认撤销"
        loading={revokeMutation.isPending}
        onConfirm={() =>
          revokeConfirmCode &&
          revokeMutation.mutate({
            userId: targetUserId,
            badgeCode: revokeConfirmCode,
            reason: revokeReason,
          })
        }
        onCancel={() => setRevokeConfirmCode(null)}
      />
    </>
  );
}
