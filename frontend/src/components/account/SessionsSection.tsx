import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Laptop, LogOut, ShieldCheck } from 'lucide-react';
import {
  listAccountSessions,
  revokeAccountSession,
  revokeOtherAccountSessions,
} from '@/api/account';
import { ConfirmDialog } from '@/components/common/ConfirmDialog';
import { EmptyState } from '@/components/common/EmptyState';
import { ErrorState, ListSkeleton } from '@/components/common/LoadingSkeleton';
import { useAuthStore } from '@/stores/authStore';
import { useRealtimeStore } from '@/stores/realtimeStore';
import type { AccountSessionItem } from '@/types/account';
import { formatDateTime } from '@/utils/format';
import { toast } from 'sonner';

/** 在线设备 / 登录会话管理分区。 */
export function SessionsSection() {
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const [pendingSession, setPendingSession] = useState<AccountSessionItem | null>(
    null,
  );
  const [revokeOthersOpen, setRevokeOthersOpen] = useState(false);

  const sessions = useQuery({
    queryKey: ['account-sessions'],
    queryFn: listAccountSessions,
  });

  const revokeMutation = useMutation({
    mutationFn: (id: string) => revokeAccountSession(id),
    onSuccess: (res) => {
      setPendingSession(null);
      if (res.currentRevoked) {
        useAuthStore.getState().clear();
        useRealtimeStore.getState().reset();
        queryClient.clear();
        toast.info('当前设备已下线，请重新登录');
        navigate('/login', { replace: true });
        return;
      }
      toast.success('已下线该设备');
      void queryClient.invalidateQueries({ queryKey: ['account-sessions'] });
    },
  });

  const revokeOthersMutation = useMutation({
    mutationFn: revokeOtherAccountSessions,
    onSuccess: (res) => {
      setRevokeOthersOpen(false);
      toast.success(`已下线 ${res.revokedCount} 台其他设备`);
      void queryClient.invalidateQueries({ queryKey: ['account-sessions'] });
    },
  });

  if (sessions.isLoading) return <ListSkeleton rows={3} />;
  if (sessions.isError || !sessions.data) {
    return (
      <ErrorState
        message={
          sessions.error instanceof Error
            ? sessions.error.message
            : '登录设备列表加载失败'
        }
        onRetry={() => void sessions.refetch()}
      />
    );
  }

  const items = sessions.data.items;
  const otherCount = items.filter((item) => !item.current).length;

  return (
    <section className="rounded-xl border border-slate-200 bg-white p-6 dark:border-slate-800 dark:bg-slate-900">
      <div className="mb-4 flex flex-wrap items-center justify-between gap-3">
        <div>
          <h2 className="text-base font-semibold text-slate-900 dark:text-slate-100">
            登录设备与会话
          </h2>
          <p className="mt-0.5 text-xs text-slate-500 dark:text-slate-400">
            当前共有 {sessions.data.total} 个活跃会话。踢出其他设备后，该设备会立即断开实时连接并下线。
          </p>
        </div>

        <button
          type="button"
          onClick={() => setRevokeOthersOpen(true)}
          disabled={otherCount === 0 || revokeOthersMutation.isPending}
          className="inline-flex items-center gap-1.5 rounded-lg border border-rose-200 px-3 py-1.5 text-xs font-medium text-rose-600 hover:bg-rose-50 disabled:cursor-not-allowed disabled:opacity-50 dark:border-rose-900/50 dark:text-rose-400 dark:hover:bg-rose-950/40"
        >
          <LogOut className="h-3.5 w-3.5" />
          下线全部其它设备
        </button>
      </div>

      {items.length === 0 ? (
        <EmptyState title="暂无活跃设备会话" className="py-10" />
      ) : (
        <div className="divide-y divide-slate-100 rounded-xl border border-slate-200 dark:divide-slate-800 dark:border-slate-800">
          {items.map((item) => (
            <div
              key={item.id}
              data-testid={`session-item-${item.id}`}
              className="flex flex-wrap items-start justify-between gap-3 p-4"
            >
              <div className="flex min-w-0 flex-1 items-start gap-3">
                <div className="mt-0.5 flex h-9 w-9 shrink-0 items-center justify-center rounded-lg bg-slate-100 text-slate-600 dark:bg-slate-800 dark:text-slate-300">
                  <Laptop className="h-4 w-4" />
                </div>

                <div className="min-w-0 flex-1">
                  <div className="flex flex-wrap items-center gap-2">
                    <span className="text-sm font-medium text-slate-900 dark:text-slate-100">
                      {item.deviceLabel}
                    </span>
                    {item.current && (
                      <span className="inline-flex items-center gap-1 rounded-full bg-emerald-50 px-2 py-0.5 text-xs font-medium text-emerald-700 dark:bg-emerald-950/60 dark:text-emerald-300">
                        <ShieldCheck className="h-3 w-3" />
                        当前设备
                      </span>
                    )}
                  </div>

                  {item.userAgent && (
                    <p className="mt-1 truncate text-xs text-slate-500 dark:text-slate-400">
                      {item.userAgent}
                    </p>
                  )}

                  <div className="mt-1.5 flex flex-wrap gap-x-4 gap-y-1 text-xs text-slate-400">
                    <span>IP：{item.ipMasked ?? '未知'}</span>
                    <span>登录：{formatDateTime(item.createdAt)}</span>
                    {item.lastUsedAt && (
                      <span>最近活跃：{formatDateTime(item.lastUsedAt)}</span>
                    )}
                    <span>有效期至：{formatDateTime(item.expiresAt)}</span>
                  </div>
                </div>
              </div>

              {item.current ? (
                <span className="text-xs text-slate-400">
                  退出请使用右上角登出
                </span>
              ) : (
                <button
                  type="button"
                  onClick={() => setPendingSession(item)}
                  className="rounded-lg border border-slate-200 px-3 py-1.5 text-xs font-medium text-rose-600 hover:bg-rose-50 dark:border-slate-700 dark:text-rose-400 dark:hover:bg-rose-950/40"
                >
                  下线
                </button>
              )}
            </div>
          ))}
        </div>
      )}

      <ConfirmDialog
        open={Boolean(pendingSession)}
        title="下线指定设备"
        description={
          pendingSession
            ? `确定要下线「${pendingSession.deviceLabel}」（${pendingSession.ipMasked ?? '未知 IP'}）吗？下线后该设备需重新登录。`
            : ''
        }
        confirmText="确认下线"
        danger
        loading={revokeMutation.isPending}
        onConfirm={() => {
          if (pendingSession) revokeMutation.mutate(pendingSession.id);
        }}
        onCancel={() => setPendingSession(null)}
      />

      <ConfirmDialog
        open={revokeOthersOpen}
        title="下线全部其它设备"
        description={`确定要立即下线除当前设备外的全部 ${otherCount} 台设备吗？`}
        confirmText="确认下线"
        danger
        loading={revokeOthersMutation.isPending}
        onConfirm={() => revokeOthersMutation.mutate()}
        onCancel={() => setRevokeOthersOpen(false)}
      />
    </section>
  );
}
