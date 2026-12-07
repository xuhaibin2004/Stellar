import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ShieldCheck } from 'lucide-react';
import {
  getNotificationPreferences,
  updateNotificationPreferences,
} from '@/api/notification';
import { SettingsNavTabs } from '@/components/common/SettingsNavTabs';
import { ErrorState, ListSkeleton } from '@/components/common/LoadingSkeleton';
import type { NotificationPreferenceResponse } from '@/types/notification';
import { cn } from '@/utils/cn';
import { toast } from 'sonner';

type PreferenceKey = keyof NotificationPreferenceResponse;

const PREFERENCE_ITEMS: {
  key: PreferenceKey;
  title: string;
  description: string;
}[] = [
  {
    key: 'mentionEnabled',
    title: '@提醒',
    description: '其他用户在帖子、提问、回答或评论中 @ 提及你时通知',
  },
  {
    key: 'commentEnabled',
    title: '评论与回复',
    description: '你的帖子、提问、回答或评论收到新回复时通知',
  },
  {
    key: 'interactionEnabled',
    title: '点赞与收藏',
    description: '帖子被点赞/收藏，或回答与评论被赞同时通知',
  },
  {
    key: 'followEnabled',
    title: '关注',
    description: '有新用户关注你时通知',
  },
  {
    key: 'qaEnabled',
    title: '问答',
    description: '你的提问收到新回答，或你的回答被题主采纳时通知',
  },
  {
    key: 'badgeEnabled',
    title: '徽章',
    description: '达成条件或获得新社区徽章时通知',
  },
];

/** 通知偏好设置：/settings/notifications（需登录）。 */
export function NotificationSettingsPage() {
  const queryClient = useQueryClient();

  const prefs = useQuery({
    queryKey: ['notification-preferences'],
    queryFn: getNotificationPreferences,
  });

  const save = useMutation({
    mutationFn: (next: NotificationPreferenceResponse) =>
      updateNotificationPreferences(next),
    onMutate: async (next) => {
      await queryClient.cancelQueries({
        queryKey: ['notification-preferences'],
      });
      const previous = queryClient.getQueryData<NotificationPreferenceResponse>([
        'notification-preferences',
      ]);
      queryClient.setQueryData(['notification-preferences'], next);
      return { previous };
    },
    onSuccess: (updated) => {
      queryClient.setQueryData(['notification-preferences'], updated);
      toast.success('通知偏好已保存');
    },
    onError: (error: Error, _next, context) => {
      if (context?.previous) {
        queryClient.setQueryData(
          ['notification-preferences'],
          context.previous,
        );
      }
      toast.error(error.message || '保存失败，请重试');
    },
  });

  const handleToggle = (key: PreferenceKey) => {
    if (!prefs.data) return;
    const next: NotificationPreferenceResponse = {
      ...prefs.data,
      [key]: !prefs.data[key],
    };
    save.mutate(next);
  };

  return (
    <div className="mx-auto max-w-2xl">
      <h1 className="mb-4 text-xl font-semibold text-slate-900 dark:text-slate-100">
        通知偏好设置
      </h1>

      <SettingsNavTabs />

      {prefs.isLoading ? (
        <ListSkeleton rows={4} />
      ) : prefs.isError || !prefs.data ? (
        <ErrorState
          message={
            prefs.error instanceof Error
              ? prefs.error.message
              : '通知偏好加载失败'
          }
          onRetry={() => void prefs.refetch()}
        />
      ) : (
        <div className="space-y-4">
          <div className="divide-y divide-slate-100 rounded-xl border border-slate-200 bg-white dark:divide-slate-800 dark:border-slate-800 dark:bg-slate-900">
            {PREFERENCE_ITEMS.map((item) => {
              const checked = prefs.data[item.key];
              return (
                <div
                  key={item.key}
                  className="flex items-center justify-between gap-4 p-5"
                >
                  <div>
                    <div className="text-sm font-medium text-slate-900 dark:text-slate-100">
                      {item.title}
                    </div>
                    <p className="mt-0.5 text-xs text-slate-500 dark:text-slate-400">
                      {item.description}
                    </p>
                  </div>

                  <button
                    type="button"
                    role="switch"
                    aria-checked={checked}
                    aria-label={item.title}
                    disabled={save.isPending}
                    onClick={() => handleToggle(item.key)}
                    className={cn(
                      'relative inline-flex h-6 w-11 shrink-0 cursor-pointer items-center rounded-full transition-colors disabled:cursor-not-allowed disabled:opacity-60',
                      checked
                        ? 'bg-brand-600'
                        : 'bg-slate-200 dark:bg-slate-700',
                    )}
                  >
                    <span
                      className={cn(
                        'inline-block h-4 w-4 transform rounded-full bg-white shadow-xs transition-transform',
                        checked ? 'translate-x-6' : 'translate-x-1',
                      )}
                    />
                  </button>
                </div>
              );
            })}
          </div>

          <div className="flex items-start gap-2.5 rounded-xl border border-slate-200 bg-slate-50 p-4 text-xs leading-relaxed text-slate-600 dark:border-slate-800 dark:bg-slate-900/60 dark:text-slate-400">
            <ShieldCheck className="mt-0.5 h-4 w-4 shrink-0 text-brand-600 dark:text-brand-400" />
            <p>
              举报结果、内容处置、账号处罚/解封、审核结果与系统通知属于安全与治理类通知，始终开启不可关闭。
            </p>
          </div>
        </div>
      )}
    </div>
  );
}
