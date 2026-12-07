import { useState } from 'react';
import { useLocation, useNavigate } from 'react-router-dom';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { UserCheck, UserPlus } from 'lucide-react';
import { followUser, unfollowUser } from '@/api/social';
import { useAuthStore } from '@/stores/authStore';
import type { Id } from '@/types/api';
import type { FollowResultResponse } from '@/types/social';
import type { UserProfile } from '@/types/user';
import { cn } from '@/utils/cn';
import { toast } from 'sonner';

/** 关注 / 取消关注按钮（未登录点击引导至登录页）。 */
export function FollowButton({
  userId,
  followed,
  onSuccess,
  className,
}: {
  userId: Id;
  followed: boolean;
  onSuccess?: (result: FollowResultResponse) => void;
  className?: string;
}) {
  const navigate = useNavigate();
  const location = useLocation();
  const queryClient = useQueryClient();
  const isLoggedIn = Boolean(useAuthStore((state) => state.accessToken));
  const [hovered, setHovered] = useState(false);

  const mutation = useMutation({
    mutationFn: () => (followed ? unfollowUser(userId) : followUser(userId)),
    onSuccess: (res) => {
      setHovered(false);
      queryClient.setQueryData<UserProfile>(
        ['user-profile', userId],
        (old) => {
          if (!old) return old;
          return {
            ...old,
            followed: res.followed,
            followerCount: res.followerCount,
          };
        },
      );
      void queryClient.invalidateQueries({
        queryKey: ['user-followers', userId],
      });
      void queryClient.invalidateQueries({ queryKey: ['user-following'] });
      onSuccess?.(res);
      toast.success(res.followed ? '已关注' : '已取消关注');
    },
    onError: (error: Error) => {
      toast.error(error.message || '操作失败');
    },
  });

  const handleClick = () => {
    if (!isLoggedIn) {
      const redirect = encodeURIComponent(
        `${location.pathname}${location.search}`,
      );
      navigate(`/login?redirect=${redirect}`);
      return;
    }
    mutation.mutate();
  };

  const label = followed ? (hovered ? '取消关注' : '已关注') : '关注';

  return (
    <button
      type="button"
      onClick={handleClick}
      onMouseEnter={() => setHovered(true)}
      onMouseLeave={() => setHovered(false)}
      disabled={mutation.isPending}
      aria-pressed={followed}
      className={cn(
        'inline-flex items-center gap-1.5 rounded-lg px-3.5 py-1.5 text-sm font-medium transition disabled:opacity-50',
        followed
          ? hovered
            ? 'border border-rose-200 bg-rose-50 text-rose-600 dark:border-rose-900/50 dark:bg-rose-950/40 dark:text-rose-400'
            : 'border border-slate-300 bg-white text-slate-700 dark:border-slate-600 dark:bg-slate-800 dark:text-slate-200'
          : 'bg-brand-600 text-white hover:bg-brand-700',
        className,
      )}
    >
      {followed ? (
        <UserCheck className="h-4 w-4" />
      ) : (
        <UserPlus className="h-4 w-4" />
      )}
      {label}
    </button>
  );
}
