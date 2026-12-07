import { useState } from 'react';
import { createPortal } from 'react-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  AlertTriangle,
  Archive,
  Clock,
  Download,
  Loader2,
  Trash2,
  X,
} from 'lucide-react';
import {
  cancelAccountDeletion,
  downloadAccountExport,
  getAccountDeletionStatus,
  getAccountExportStatus,
  requestAccountDeletion,
  requestAccountExport,
  resendAccountDeletion,
} from '@/api/account';
import { ConfirmDialog } from '@/components/common/ConfirmDialog';
import { ErrorState, ListSkeleton } from '@/components/common/LoadingSkeleton';
import type { AccountSecurityResponse } from '@/types/account';
import { type ApiError, ErrorCode } from '@/types/api';
import { formatDateTime } from '@/utils/format';
import { cn } from '@/utils/cn';
import { toast } from 'sonner';

const EXPORT_STATUS_META: Record<string, { label: string; badge: string }> = {
  PENDING: {
    label: '排队中',
    badge: 'bg-amber-50 text-amber-700 dark:bg-amber-950/60 dark:text-amber-300',
  },
  RUNNING: {
    label: '打包中',
    badge: 'bg-sky-50 text-sky-700 dark:bg-sky-950/60 dark:text-sky-300',
  },
  COMPLETED: {
    label: '已完成',
    badge:
      'bg-emerald-50 text-emerald-700 dark:bg-emerald-950/60 dark:text-emerald-300',
  },
  FAILED: {
    label: '生成失败',
    badge: 'bg-rose-50 text-rose-700 dark:bg-rose-950/60 dark:text-rose-300',
  },
};

function formatFileSize(sizeStr: string | null): string {
  if (!sizeStr) return '—';
  const bytes = Number(sizeStr);
  if (!Number.isFinite(bytes) || bytes < 0) return '—';
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(2)} MB`;
}

/** 个人数据导出与账号冷静期注销分区。 */
export function DataPrivacySection({
  security,
  onGoVerifyEmail,
  onGoSetPassword,
}: {
  security: AccountSecurityResponse;
  onGoVerifyEmail: () => void;
  onGoSetPassword: () => void;
}) {
  const queryClient = useQueryClient();
  const [downloading, setDownloading] = useState(false);
  const [deleteModalOpen, setDeleteModalOpen] = useState(false);
  const [cancelOpen, setCancelOpen] = useState(false);
  const [password, setPassword] = useState('');
  const [totpCode, setTotpCode] = useState('');
  const [needVerifyNotice, setNeedVerifyNotice] = useState(false);

  // ===== 数据导出 =====
  const exportStatus = useQuery({
    queryKey: ['account-export'],
    queryFn: getAccountExportStatus,
    refetchInterval: (query) => {
      const s = query.state.data?.status;
      return s === 'PENDING' || s === 'RUNNING' ? 3000 : false;
    },
  });

  const requestExportMutation = useMutation({
    mutationFn: requestAccountExport,
    onSuccess: () => {
      toast.success('个人数据导出任务已创建，正在打包…');
      void queryClient.invalidateQueries({ queryKey: ['account-export'] });
    },
  });

  const handleDownloadExport = async () => {
    setDownloading(true);
    try {
      await downloadAccountExport(exportStatus.data?.exportId);
      toast.success('开始下载个人数据压缩包');
    } catch (error) {
      toast.error(error instanceof Error ? error.message : '下载失败');
    } finally {
      setDownloading(false);
    }
  };

  // ===== 账号注销 =====
  const deletionStatus = useQuery({
    queryKey: ['account-deletion'],
    queryFn: getAccountDeletionStatus,
  });

  const requestDeletionMutation = useMutation({
    mutationFn: () =>
      requestAccountDeletion({
        password,
        totpCode: security.twoFactorEnabled ? totpCode.trim() : undefined,
      }),
    onSuccess: (res) => {
      setDeleteModalOpen(false);
      setPassword('');
      setTotpCode('');
      setNeedVerifyNotice(false);
      void queryClient.invalidateQueries({ queryKey: ['account-deletion'] });
      if (res.mailStatus === 'QUEUED') {
        toast.success(
          `注销确认邮件已发送至 ${res.emailMasked ?? '绑定邮箱'}，请在 ${formatDateTime(res.expiresAt)} 前完成确认`,
        );
      } else if (res.mailStatus === 'ALREADY_REQUESTED') {
        toast.info(
          `已有进行中的注销确认请求（有效期至 ${formatDateTime(res.expiresAt)}），如需重新发信请点击补发确认邮件`,
        );
      } else {
        toast.warning(
          `注销申请已记录，但邮件投递未完成（${res.mailStatus}），请尝试补发确认邮件`,
        );
      }
    },
    onError: (error: ApiError) => {
      if (error.code === ErrorCode.EMAIL_NOT_VERIFIED) {
        setNeedVerifyNotice(true);
      }
    },
  });

  const resendMutation = useMutation({
    mutationFn: resendAccountDeletion,
    onSuccess: (res) => {
      void queryClient.invalidateQueries({ queryKey: ['account-deletion'] });
      if (res.mailStatus === 'QUEUED') {
        toast.success(`注销确认邮件已补发至 ${res.emailMasked ?? '绑定邮箱'}`);
      } else {
        toast.warning(`补发未入队（${res.mailStatus}），请稍后重试`);
      }
    },
  });

  const cancelMutation = useMutation({
    mutationFn: cancelAccountDeletion,
    onSuccess: () => {
      setCancelOpen(false);
      toast.success('已撤销账号注销申请');
      void queryClient.invalidateQueries({ queryKey: ['account-deletion'] });
    },
  });

  const exp = exportStatus.data;
  const isExportInProgress = exp?.status === 'PENDING' || exp?.status === 'RUNNING';
  const exportMeta = exp?.status ? EXPORT_STATUS_META[exp.status] : null;

  return (
    <div className="space-y-6">
      {/* 1. 个人数据导出 */}
      <section className="rounded-xl border border-slate-200 bg-white p-6 dark:border-slate-800 dark:bg-slate-900">
        <div className="flex flex-wrap items-start justify-between gap-3">
          <div className="flex items-center gap-2">
            <Archive className="h-5 w-5 text-brand-600 dark:text-brand-400" />
            <div>
              <h2 className="text-base font-semibold text-slate-900 dark:text-slate-100">
                个人数据导出
              </h2>
              <p className="mt-0.5 text-xs text-slate-500 dark:text-slate-400">
                打包你的个人资料、帖子、问答、声望与互动数据（导出包保留 7 天）。
              </p>
            </div>
          </div>

          <button
            type="button"
            onClick={() => requestExportMutation.mutate()}
            disabled={isExportInProgress || requestExportMutation.isPending}
            className="rounded-lg bg-brand-600 px-3.5 py-1.5 text-xs font-medium text-white hover:bg-brand-700 disabled:cursor-not-allowed disabled:opacity-50"
          >
            {isExportInProgress
              ? '正在生成…'
              : requestExportMutation.isPending
                ? '提交中…'
                : '申请导出数据'}
          </button>
        </div>

        <div className="mt-4">
          {exportStatus.isLoading ? (
            <ListSkeleton rows={1} />
          ) : exportStatus.isError ? (
            <ErrorState
              message={
                exportStatus.error instanceof Error
                  ? exportStatus.error.message
                  : '导出状态获取失败'
              }
              onRetry={() => void exportStatus.refetch()}
            />
          ) : !exp?.exportId || !exp.status ? (
            <p className="rounded-lg bg-slate-50 px-4 py-3 text-sm text-slate-500 dark:bg-slate-800/70 dark:text-slate-400">
              尚未申请过数据导出。点击右上角「申请导出数据」可随时生成数据包。
            </p>
          ) : (
            <div className="rounded-xl border border-slate-200 bg-slate-50/70 p-4 dark:border-slate-700 dark:bg-slate-800/40">
              <div className="flex flex-wrap items-center justify-between gap-3">
                <div className="flex items-center gap-2">
                  <span className="text-sm font-medium text-slate-800 dark:text-slate-200">
                    最近任务 #{exp.exportId}
                  </span>
                  {exportMeta && (
                    <span
                      className={cn(
                        'inline-flex items-center gap-1 rounded-full px-2.5 py-0.5 text-xs font-medium',
                        exportMeta.badge,
                      )}
                    >
                      {isExportInProgress && (
                        <Loader2 className="h-3 w-3 animate-spin" />
                      )}
                      {exportMeta.label}
                    </span>
                  )}
                </div>

                {exp.downloadable && (
                  <button
                    type="button"
                    onClick={() => void handleDownloadExport()}
                    disabled={downloading}
                    className="inline-flex items-center gap-1.5 rounded-lg bg-emerald-600 px-3.5 py-1.5 text-xs font-medium text-white hover:bg-emerald-700 disabled:opacity-50"
                  >
                    <Download className="h-3.5 w-3.5" />
                    {downloading ? '下载中…' : '下载数据压缩包'}
                  </button>
                )}
              </div>

              <div className="mt-2 flex flex-wrap gap-x-5 gap-y-1 text-xs text-slate-500 dark:text-slate-400">
                <span>申请时间：{formatDateTime(exp.createdAt)}</span>
                {exp.completedAt && (
                  <span>完成时间：{formatDateTime(exp.completedAt)}</span>
                )}
                {exp.fileSize && (
                  <span>文件大小：{formatFileSize(exp.fileSize)}</span>
                )}
              </div>

              {exp.status === 'COMPLETED' && !exp.downloadable && (
                <p className="mt-2 text-xs text-amber-600 dark:text-amber-400">
                  该导出包已超过保留期或文件不可用，请重新申请导出。
                </p>
              )}

              {exp.status === 'FAILED' && exp.error && (
                <p className="mt-2 text-xs text-rose-600 dark:text-rose-400">
                  失败原因：{exp.error}
                </p>
              )}
            </div>
          )}
        </div>
      </section>

      {/* 2. 账号注销冷静期 */}
      <section className="rounded-xl border border-rose-200 bg-white p-6 dark:border-rose-900/50 dark:bg-slate-900">
        <div className="flex items-center gap-2 text-rose-600 dark:text-rose-400">
          <Trash2 className="h-5 w-5" />
          <h2 className="text-base font-semibold text-slate-900 dark:text-slate-100">
            注销账号
          </h2>
        </div>

        <p className="mt-2 text-sm text-slate-600 dark:text-slate-300">
          账号确认永久注销后将不可撤销，个人资料将被匿名化处理且全部登录会话立即失效。建议在注销前先完成个人数据导出。
        </p>

        <div className="mt-4">
          {deletionStatus.isLoading ? (
            <ListSkeleton rows={1} />
          ) : deletionStatus.isError ? (
            <ErrorState
              message={
                deletionStatus.error instanceof Error
                  ? deletionStatus.error.message
                  : '注销状态获取失败'
              }
              onRetry={() => void deletionStatus.refetch()}
            />
          ) : deletionStatus.data?.pending ? (
            <div className="rounded-xl border border-amber-300 bg-amber-50 p-4 dark:border-amber-800 dark:bg-amber-950/30">
              <div className="flex items-start gap-2.5 text-amber-800 dark:text-amber-200">
                <Clock className="mt-0.5 h-5 w-5 shrink-0" />
                <div className="flex-1 text-sm">
                  <div className="font-semibold">注销申请等待邮箱确认中</div>
                  <p className="mt-1 text-xs leading-relaxed">
                    发起时间：{formatDateTime(deletionStatus.data.requestedAt)} ·
                    确认截止：<strong>{formatDateTime(deletionStatus.data.expiresAt)}</strong>
                  </p>
                  <p className="mt-1 text-xs">
                    点击绑定邮箱中的确认链接后将立即永久注销；如改变主意，可随时撤销本次申请。
                  </p>
                </div>
              </div>

              <div className="mt-4 flex flex-wrap gap-2">
                <button
                  type="button"
                  onClick={() => resendMutation.mutate()}
                  disabled={resendMutation.isPending}
                  className="rounded-lg border border-amber-400 bg-white px-3.5 py-1.5 text-xs font-medium text-amber-800 hover:bg-amber-100 disabled:opacity-50 dark:border-amber-700 dark:bg-slate-900 dark:text-amber-200"
                >
                  {resendMutation.isPending ? '发送中…' : '补发确认邮件'}
                </button>
                <button
                  type="button"
                  onClick={() => setCancelOpen(true)}
                  disabled={cancelMutation.isPending}
                  className="rounded-lg bg-slate-900 px-3.5 py-1.5 text-xs font-medium text-white hover:bg-slate-800 disabled:opacity-50 dark:bg-slate-700"
                >
                  撤销注销申请
                </button>
              </div>
            </div>
          ) : !security.hasPassword ? (
            <div className="flex flex-wrap items-center justify-between gap-3 rounded-lg border border-amber-200 bg-amber-50 p-3.5 text-xs text-amber-800 dark:border-amber-900/50 dark:bg-amber-950/30 dark:text-amber-300">
              <span>申请注销前需验证账号密码，请先在「安全概览」设置初始本地密码。</span>
              <button
                type="button"
                onClick={onGoSetPassword}
                className="rounded-lg bg-amber-600 px-3 py-1 text-xs font-medium text-white hover:bg-amber-700"
              >
                去设置密码
              </button>
            </div>
          ) : (
            <button
              type="button"
              onClick={() => {
                setNeedVerifyNotice(false);
                setDeleteModalOpen(true);
              }}
              className="rounded-lg border border-rose-300 px-4 py-2 text-sm font-medium text-rose-600 hover:bg-rose-50 dark:border-rose-800 dark:text-rose-400 dark:hover:bg-rose-950/40"
            >
              申请注销账号
            </button>
          )}
        </div>
      </section>

      <ConfirmDialog
        open={cancelOpen}
        title="撤销注销申请"
        description="撤销后当前注销确认链接将立即作废，账号保持正常使用。"
        confirmText="确认撤销"
        loading={cancelMutation.isPending}
        onConfirm={() => cancelMutation.mutate()}
        onCancel={() => setCancelOpen(false)}
      />

      {deleteModalOpen &&
        createPortal(
          <div
            className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/50 p-4 backdrop-blur-xs"
            role="dialog"
            aria-modal="true"
            aria-labelledby="delete-account-modal-title"
            onClick={() =>
              !requestDeletionMutation.isPending && setDeleteModalOpen(false)
            }
          >
            <div
              className="w-full max-w-md rounded-xl border border-slate-200 bg-white p-6 shadow-xl dark:border-slate-700 dark:bg-slate-900"
              onClick={(e) => e.stopPropagation()}
            >
              <div className="flex items-start justify-between gap-4">
                <div className="flex items-center gap-2 text-rose-600 dark:text-rose-400">
                  <AlertTriangle className="h-5 w-5" />
                  <h3
                    id="delete-account-modal-title"
                    className="text-base font-semibold text-slate-900 dark:text-slate-100"
                  >
                    确认发起账号注销申请
                  </h3>
                </div>
                <button
                  type="button"
                  onClick={() => setDeleteModalOpen(false)}
                  disabled={requestDeletionMutation.isPending}
                  aria-label="关闭"
                  className="rounded-lg p-1 text-slate-400 hover:bg-slate-100 dark:hover:bg-slate-800"
                >
                  <X className="h-4 w-4" />
                </button>
              </div>

              <p className="mt-2 text-sm text-slate-600 dark:text-slate-300">
                提交后系统将向你已验证的邮箱发送最终注销确认链接；在邮箱内确认前，账号仍可正常使用或随时撤销。
              </p>

              {needVerifyNotice && (
                <div
                  role="alert"
                  className="mt-3 flex items-center justify-between gap-2 rounded-lg border border-amber-200 bg-amber-50 p-3 text-xs text-amber-800 dark:border-amber-900/50 dark:bg-amber-950/30 dark:text-amber-300"
                >
                  <span>请先验证邮箱后再发起账号注销。</span>
                  <button
                    type="button"
                    onClick={() => {
                      setDeleteModalOpen(false);
                      onGoVerifyEmail();
                    }}
                    className="shrink-0 rounded bg-amber-600 px-2.5 py-1 text-white"
                  >
                    去验证
                  </button>
                </div>
              )}

              <div className="mt-4 space-y-3">
                <div>
                  <label
                    htmlFor="deletion-password"
                    className="block text-xs font-medium text-slate-700 dark:text-slate-200"
                  >
                    当前密码
                  </label>
                  <input
                    id="deletion-password"
                    type="password"
                    value={password}
                    onChange={(e) => setPassword(e.target.value)}
                    placeholder="请输入当前登录密码"
                    className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm outline-none focus:border-brand-500 dark:border-slate-600 dark:bg-slate-800"
                  />
                </div>

                {security.twoFactorEnabled && (
                  <div>
                    <label
                      htmlFor="deletion-totp"
                      className="block text-xs font-medium text-slate-700 dark:text-slate-200"
                    >
                      两步验证码（6 位动态码或恢复码）
                    </label>
                    <input
                      id="deletion-totp"
                      type="text"
                      value={totpCode}
                      onChange={(e) => setTotpCode(e.target.value)}
                      placeholder="6 位数字或恢复码"
                      className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 font-mono text-sm outline-none focus:border-brand-500 dark:border-slate-600 dark:bg-slate-800"
                    />
                  </div>
                )}
              </div>

              <div className="mt-6 flex justify-end gap-3">
                <button
                  type="button"
                  onClick={() => setDeleteModalOpen(false)}
                  disabled={requestDeletionMutation.isPending}
                  className="rounded-lg border border-slate-300 px-4 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50 dark:border-slate-600 dark:text-slate-200 dark:hover:bg-slate-800"
                >
                  取消
                </button>
                <button
                  type="button"
                  onClick={() => requestDeletionMutation.mutate()}
                  disabled={
                    requestDeletionMutation.isPending ||
                    !password ||
                    (security.twoFactorEnabled && totpCode.trim().length === 0)
                  }
                  className="rounded-lg bg-rose-600 px-4 py-2 text-sm font-medium text-white hover:bg-rose-700 disabled:opacity-50"
                >
                  {requestDeletionMutation.isPending ? '提交中…' : '发送注销确认信'}
                </button>
              </div>
            </div>
          </div>,
          document.body,
        )}
    </div>
  );
}
