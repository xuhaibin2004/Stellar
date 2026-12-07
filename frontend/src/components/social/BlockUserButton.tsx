import { useState } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { ShieldBan, ShieldCheck } from 'lucide-react';
import { blockUser, unblockUser } from '@/api/social';
import { ConfirmDialog } from '@/components/common/ConfirmDialog';
import type { Id } from '@/types/api';
import type { BlockResultResponse } from '@/types/social';
import { cn } from '@/utils/cn';
import { toast } from 'sonner';

/** 拉黑 / 解除拉黑按钮（拉黑操作需二次确认）。 */
export function BlockUserButton({
  userId,
  nickname,
  blocked,
  variant = 'button',
  onBeforeOpen,
  onSuccess,
  className,
}: {
  userId: Id;
  nickname: string;
  blocked: boolean;
  variant?: 'button' | 'menu-item';
  onBeforeOpen?: () => void;
  onSuccess?: (result: BlockResultResponse) => void;
  className?: string;
}) {
  const queryClient = useQueryClient();
  const [confirmOpen, setConfirmOpen] = useState(false);

  const blockMutation = useMutation({
    mutationFn: () => blockUser(userId),
    onSuccess: (res) => {
      setConfirmOpen(false);
      void queryClient.invalidateQueries({ queryKey: ['user-profile', userId] });
      void queryClient.invalidateQueries({
        queryKey: ['user-followers', userId],
      });
      void queryClient.invalidateQueries({
        queryKey: ['user-following', userId],
      });
      void queryClient.invalidateQueries({ queryKey: ['my-blocks'] });
      void queryClient.invalidateQueries({ queryKey: ['conversations'] });
      void queryClient.invalidateQueries({ queryKey: ['notifications'] });
      onSuccess?.(res);
      toast.success('已拉黑该用户');
    },
    onError: (error: Error) => {
      toast.error(error.message || '拉黑失败');
    },
  });

  const unblockMutation = useMutation({
    mutationFn: () => unblockUser(userId),
    onSuccess: (res) => {
      void queryClient.invalidateQueries({ queryKey: ['user-profile', userId] });
      void queryClient.invalidateQueries({ queryKey: ['my-blocks'] });
      onSuccess?.(res);
      toast.success('已解除拉黑');
    },
    onError: (error: Error) => {
      toast.error(error.message || '解除拉黑失败');
    },
  });

  const handleClick = () => {
    if (blocked) {
      unblockMutation.mutate();
      return;
    }
    onBeforeOpen?.();
    setConfirmOpen(true);
  };

  return (
    <>
      <button
        type="button"
        onClick={handleClick}
        disabled={blockMutation.isPending || unblockMutation.isPending}
        className={cn(
          variant === 'menu-item'
            ? 'flex w-full items-center gap-2 px-3 py-2 text-left text-sm text-rose-600 transition hover:bg-rose-50 disabled:opacity-50 dark:text-rose-400 dark:hover:bg-rose-950/40'
            : blocked
              ? 'inline-flex items-center gap-1.5 rounded-lg border border-slate-300 bg-white px-3.5 py-1.5 text-sm font-medium text-slate-700 hover:bg-slate-50 disabled:opacity-50 dark:border-slate-600 dark:bg-slate-800 dark:text-slate-200 dark:hover:bg-slate-700'
              : 'inline-flex items-center gap-1.5 rounded-lg border border-rose-200 px-3.5 py-1.5 text-sm font-medium text-rose-600 hover:bg-rose-50 disabled:opacity-50 dark:border-rose-900/50 dark:text-rose-400 dark:hover:bg-rose-950/40',
          className,
        )}
      >
        {blocked ? (
          <>
            <ShieldCheck className="h-4 w-4" />
            {unblockMutation.isPending ? '处理中…' : '解除拉黑'}
          </>
        ) : (
          <>
            <ShieldBan className="h-4 w-4" />
            拉黑用户
          </>
        )}
      </button>

      <ConfirmDialog
        open={confirmOpen}
        title={`拉黑 ${nickname}`}
        description="拉黑后将自动双向取消关注，且双方无法互发私信、评论或收到彼此互动通知。确定要拉黑该用户吗？"
        confirmText="确认拉黑"
        danger
        loading={blockMutation.isPending}
        onConfirm={() => blockMutation.mutate()}
        onCancel={() => setConfirmOpen(false)}
      />
    </>
  );
}
