import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  AlertTriangle,
  Clock,
  Mail,
  Send,
  ShieldCheck,
} from 'lucide-react';
import {
  getEmailPreferences,
  getEmailSuppression,
  sendTestEmail,
  updateEmailPreferences,
} from '@/api/email';
import { SettingsNavTabs } from '@/components/common/SettingsNavTabs';
import { ErrorState, ListSkeleton } from '@/components/common/LoadingSkeleton';
import type {
  EmailPreferenceResponse,
  UpdateEmailPreferenceRequest,
} from '@/types/email';
import { formatDateTime } from '@/utils/format';
import { cn } from '@/utils/cn';
import { toast } from 'sonner';

type BooleanPrefKey =
  | 'enabled'
  | 'commentEnabled'
  | 'mentionEnabled'
  | 'qaEnabled'
  | 'followEnabled'
  | 'digestEnabled'
  | 'quietEnabled';

const CATEGORY_ITEMS: {
  key: Exclude<BooleanPrefKey, 'enabled' | 'quietEnabled'>;
  title: string;
  description: string;
}[] = [
  {
    key: 'commentEnabled',
    title: '评论与回复',
    description: '帖子、提问、回答或评论收到新回复时通过邮件提醒',
  },
  {
    key: 'mentionEnabled',
    title: '@提醒',
    description: '有人在内容或评论中 @ 提及你时发送邮件',
  },
  {
    key: 'qaEnabled',
    title: '问答动态',
    description: '提问收到新回答或回答被题主采纳时发送邮件',
  },
  {
    key: 'followEnabled',
    title: '关注提醒',
    description: '有新用户关注你时发送邮件',
  },
  {
    key: 'digestEnabled',
    title: '通知摘要',
    description: '定期汇总未读社区动态的摘要邮件',
  },
];

function toUpdatePayload(
  pref: EmailPreferenceResponse,
  overrides: Partial<UpdateEmailPreferenceRequest> = {},
): UpdateEmailPreferenceRequest {
  return {
    enabled: overrides.enabled ?? pref.enabled,
    commentEnabled: overrides.commentEnabled ?? pref.commentEnabled,
    mentionEnabled: overrides.mentionEnabled ?? pref.mentionEnabled,
    qaEnabled: overrides.qaEnabled ?? pref.qaEnabled,
    followEnabled: overrides.followEnabled ?? pref.followEnabled,
    digestEnabled: overrides.digestEnabled ?? pref.digestEnabled,
    quietEnabled: overrides.quietEnabled ?? pref.quietEnabled,
    quietStart: overrides.quietStart ?? pref.quietStart,
    quietEnd: overrides.quietEnd ?? pref.quietEnd,
  };
}

/** 邮件偏好设置：/settings/email（需登录）。 */
export function EmailPreferencesPage() {
  const queryClient = useQueryClient();
  const [quietStart, setQuietStart] = useState('22:00');
  const [quietEnd, setQuietEnd] = useState('08:00');

  const prefs = useQuery({
    queryKey: ['email-preferences'],
    queryFn: getEmailPreferences,
  });

  const suppression = useQuery({
    queryKey: ['email-suppression'],
    queryFn: getEmailSuppression,
  });

  useEffect(() => {
    if (!prefs.data) return;
    setQuietStart(prefs.data.quietStart || '22:00');
    setQuietEnd(prefs.data.quietEnd || '08:00');
  }, [prefs.data]);

  const saveMutation = useMutation({
    mutationFn: updateEmailPreferences,
    onSuccess: (updated) => {
      queryClient.setQueryData(['email-preferences'], updated);
      toast.success('邮件偏好已保存');
    },
  });

  const testMutation = useMutation({
    mutationFn: sendTestEmail,
    onSuccess: (res) => {
      if (res.queued) {
        toast.success('测试邮件已入队，请稍后前往绑定邮箱查收');
      }
    },
  });

  const handleToggle = (key: BooleanPrefKey) => {
    const current = prefs.data;
    if (!current || !current.emailAvailable) return;
    const nextQuietStart =
      quietStart && quietEnd && quietStart !== quietEnd
        ? quietStart
        : current.quietStart;
    const nextQuietEnd =
      quietStart && quietEnd && quietStart !== quietEnd
        ? quietEnd
        : current.quietEnd;

    saveMutation.mutate(
      toUpdatePayload(current, {
        [key]: !current[key],
        quietStart: nextQuietStart,
        quietEnd: nextQuietEnd,
      }),
    );
  };

  const handleSaveQuietHours = () => {
    const current = prefs.data;
    if (!current || !current.emailAvailable) return;
    if (!quietStart || !quietEnd) {
      toast.error('请选择完整的免打扰起止时间');
      return;
    }
    if (quietStart === quietEnd) {
      toast.error('免打扰开始与结束时间不能相同');
      return;
    }
    saveMutation.mutate(
      toUpdatePayload(current, {
        quietStart,
        quietEnd,
      }),
    );
  };

  const renderSwitch = (
    checked: boolean,
    label: string,
    disabled: boolean,
    onClick: () => void,
  ) => (
    <button
      type="button"
      role="switch"
      aria-checked={checked}
      aria-label={label}
      disabled={disabled}
      onClick={onClick}
      className={cn(
        'relative inline-flex h-6 w-11 shrink-0 cursor-pointer items-center rounded-full transition-colors disabled:cursor-not-allowed disabled:opacity-50',
        checked ? 'bg-brand-600' : 'bg-slate-200 dark:bg-slate-700',
      )}
    >
      <span
        className={cn(
          'inline-block h-4 w-4 transform rounded-full bg-white shadow-xs transition-transform',
          checked ? 'translate-x-6' : 'translate-x-1',
        )}
      />
    </button>
  );

  const quietDirty = Boolean(
    prefs.data &&
      (quietStart !== prefs.data.quietStart || quietEnd !== prefs.data.quietEnd),
  );

  return (
    <div className="mx-auto max-w-3xl">
      <h1 className="mb-4 text-xl font-semibold text-slate-900 dark:text-slate-100">
        邮件通知偏好
      </h1>

      <SettingsNavTabs />

      {/* 邮箱退信抑制警告 */}
      {suppression.data?.suppressed && (
        <div
          role="alert"
          className="mb-4 flex items-start gap-3 rounded-xl border border-rose-300 bg-rose-50 p-4 text-sm text-rose-800 dark:border-rose-900/60 dark:bg-rose-950/40 dark:text-rose-200"
        >
          <AlertTriangle className="mt-0.5 h-5 w-5 shrink-0 text-rose-600 dark:text-rose-400" />
          <div className="flex-1">
            <p className="font-semibold">
              你的邮箱因永久退信（{suppression.data.reason ?? 'BOUNCE_PERMANENT'}）已被系统暂停投递
            </p>
            <p className="mt-1 text-xs leading-relaxed">
              {suppression.data.createdAt
                ? `记录时间：${formatDateTime(suppression.data.createdAt)}。`
                : ''}
              请前往账号安全设置更换可用邮箱，或联系管理员解除抑制。
            </p>
            <Link
              to="/settings/account"
              className="mt-2 inline-block text-xs font-medium underline"
            >
              前往账号安全更换邮箱 →
            </Link>
          </div>
        </div>
      )}

      {prefs.isLoading ? (
        <ListSkeleton rows={4} />
      ) : prefs.isError || !prefs.data ? (
        <ErrorState
          message={
            prefs.error instanceof Error
              ? prefs.error.message
              : '邮件偏好加载失败'
          }
          onRetry={() => void prefs.refetch()}
        />
      ) : (
        <div className="space-y-4">
          {!prefs.data.emailAvailable && (
            <div className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-amber-200 bg-amber-50 p-4 text-sm text-amber-800 dark:border-amber-900/50 dark:bg-amber-950/30 dark:text-amber-300">
              <span>当前账号尚未绑定可用邮箱，无法开启邮件通知。</span>
              <Link
                to="/settings/account"
                className="rounded-lg bg-amber-600 px-3 py-1.5 text-xs font-medium text-white hover:bg-amber-700"
              >
                前往绑定邮箱
              </Link>
            </div>
          )}

          {/* 总开关与接收邮箱 */}
          <div className="rounded-xl border border-slate-200 bg-white p-5 dark:border-slate-800 dark:bg-slate-900">
            <div className="flex items-center justify-between gap-4">
              <div className="flex items-start gap-3">
                <Mail className="mt-0.5 h-5 w-5 text-brand-600 dark:text-brand-400" />
                <div>
                  <div className="text-sm font-semibold text-slate-900 dark:text-slate-100">
                    接收邮件通知（总开关）
                  </div>
                  <p className="mt-0.5 text-xs text-slate-500 dark:text-slate-400">
                    当前接收邮箱：
                    <span className="font-mono font-medium text-slate-700 dark:text-slate-200">
                      {prefs.data.email ?? '未设置'}
                    </span>
                    {prefs.data.lastSentAt && (
                      <span className="ml-3">
                        最近投递：{formatDateTime(prefs.data.lastSentAt)}
                      </span>
                    )}
                  </p>
                </div>
              </div>

              {renderSwitch(
                prefs.data.enabled,
                '接收邮件通知',
                !prefs.data.emailAvailable || saveMutation.isPending,
                () => handleToggle('enabled'),
              )}
            </div>
          </div>

          {/* 5 类细项开关 */}
          <div className="divide-y divide-slate-100 rounded-xl border border-slate-200 bg-white dark:divide-slate-800 dark:border-slate-800 dark:bg-slate-900">
            {CATEGORY_ITEMS.map((item) => (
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

                {renderSwitch(
                  prefs.data[item.key],
                  item.title,
                  !prefs.data.emailAvailable || saveMutation.isPending,
                  () => handleToggle(item.key),
                )}
              </div>
            ))}
          </div>

          {/* 免打扰时段 */}
          <div className="rounded-xl border border-slate-200 bg-white p-5 dark:border-slate-800 dark:bg-slate-900">
            <div className="flex items-center justify-between gap-4">
              <div className="flex items-start gap-2.5">
                <Clock className="mt-0.5 h-5 w-5 text-brand-600 dark:text-brand-400" />
                <div>
                  <div className="text-sm font-medium text-slate-900 dark:text-slate-100">
                    邮件免打扰时段（北京时间 Asia/Shanghai）
                  </div>
                  <p className="mt-0.5 text-xs text-slate-500 dark:text-slate-400">
                    免打扰期间的互动通知将延迟至结束时间后统一投递（账号安全类邮件不受影响）。
                  </p>
                </div>
              </div>

              {renderSwitch(
                prefs.data.quietEnabled,
                '邮件免打扰开关',
                !prefs.data.emailAvailable || saveMutation.isPending,
                () => handleToggle('quietEnabled'),
              )}
            </div>

            <div className="mt-4 flex flex-wrap items-end gap-3 border-t border-slate-100 pt-4 dark:border-slate-800">
              <div>
                <label
                  htmlFor="quiet-start"
                  className="block text-xs text-slate-500 dark:text-slate-400"
                >
                  开始时间
                </label>
                <input
                  id="quiet-start"
                  type="time"
                  value={quietStart}
                  onChange={(e) => setQuietStart(e.target.value)}
                  disabled={!prefs.data.emailAvailable}
                  className="mt-1 rounded-lg border border-slate-300 px-3 py-1.5 text-sm outline-none focus:border-brand-500 disabled:opacity-50 dark:border-slate-600 dark:bg-slate-800"
                />
              </div>

              <span className="pb-2 text-sm text-slate-400">至</span>

              <div>
                <label
                  htmlFor="quiet-end"
                  className="block text-xs text-slate-500 dark:text-slate-400"
                >
                  结束时间
                </label>
                <input
                  id="quiet-end"
                  type="time"
                  value={quietEnd}
                  onChange={(e) => setQuietEnd(e.target.value)}
                  disabled={!prefs.data.emailAvailable}
                  className="mt-1 rounded-lg border border-slate-300 px-3 py-1.5 text-sm outline-none focus:border-brand-500 disabled:opacity-50 dark:border-slate-600 dark:bg-slate-800"
                />
              </div>

              <button
                type="button"
                onClick={handleSaveQuietHours}
                disabled={
                  !prefs.data.emailAvailable ||
                  !quietDirty ||
                  saveMutation.isPending
                }
                className="rounded-lg bg-brand-600 px-3.5 py-2 text-xs font-medium text-white hover:bg-brand-700 disabled:cursor-not-allowed disabled:opacity-50"
              >
                {saveMutation.isPending ? '保存中…' : '保存免打扰时间'}
              </button>
            </div>
          </div>

          {/* 发送测试邮件 */}
          <div className="flex flex-wrap items-center justify-between gap-4 rounded-xl border border-slate-200 bg-white p-5 dark:border-slate-800 dark:bg-slate-900">
            <div>
              <div className="text-sm font-medium text-slate-900 dark:text-slate-100">
                验证邮件可达性
              </div>
              <p className="mt-0.5 text-xs text-slate-500 dark:text-slate-400">
                立即向当前绑定邮箱发送一封测试邮件（每分钟限 1 封）。
              </p>
            </div>
            <button
              type="button"
              onClick={() => testMutation.mutate()}
              disabled={!prefs.data.emailAvailable || testMutation.isPending}
              className="inline-flex items-center gap-1.5 rounded-lg border border-slate-300 px-4 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50 disabled:cursor-not-allowed disabled:opacity-50 dark:border-slate-600 dark:text-slate-200 dark:hover:bg-slate-800"
            >
              <Send className="h-4 w-4" />
              {testMutation.isPending ? '发送中…' : '发送测试邮件'}
            </button>
          </div>

          <div className="flex items-start gap-2.5 rounded-xl border border-slate-200 bg-slate-50 p-4 text-xs leading-relaxed text-slate-600 dark:border-slate-800 dark:bg-slate-900/60 dark:text-slate-400">
            <ShieldCheck className="mt-0.5 h-4 w-4 shrink-0 text-brand-600 dark:text-brand-400" />
            <p>
              邮箱验证、密码重置、账号注销及账号安全提醒属于安全类关键邮件，不受邮件开关与免打扰时段限制。
            </p>
          </div>
        </div>
      )}
    </div>
  );
}
