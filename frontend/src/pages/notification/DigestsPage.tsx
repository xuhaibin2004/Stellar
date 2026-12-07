import { useEffect, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  ArrowLeft,
  CalendarClock,
  ChevronDown,
  ChevronUp,
  FileText,
  Sparkles,
} from 'lucide-react';
import {
  generateDigestNow,
  getDigestSettings,
  listDigests,
  updateDigestSettings,
} from '@/api/notification';
import { EmptyState } from '@/components/common/EmptyState';
import { ErrorState, ListSkeleton } from '@/components/common/LoadingSkeleton';
import { Pagination } from '@/components/content/Pagination';
import type {
  DigestFrequency,
  UpdateNotificationDigestSettingRequest,
} from '@/types/notification';
import { formatDateTime } from '@/utils/format';
import { cn } from '@/utils/cn';
import { toast } from 'sonner';

const WEEKDAYS = [
  { value: 1, label: '周一' },
  { value: 2, label: '周二' },
  { value: 3, label: '周三' },
  { value: 4, label: '周四' },
  { value: 5, label: '周五' },
  { value: 6, label: '周六' },
  { value: 7, label: '周日' },
];

const HOURS = Array.from({ length: 24 }, (_, hour) => ({
  value: hour,
  label: `${String(hour).padStart(2, '0')}:00`,
}));

/** 通知摘要列表与设置页：/notifications/digests（需登录）。 */
export function DigestsPage() {
  const navigate = useNavigate();
  const queryClient = useQueryClient();

  const [page, setPage] = useState(1);
  const [settingsExpanded, setSettingsExpanded] = useState(true);
  const [formState, setFormState] =
    useState<UpdateNotificationDigestSettingRequest>({
      enabled: false,
      frequency: 'DAILY',
      deliveryHour: 9,
      deliveryDayOfWeek: 1,
    });

  const settingQuery = useQuery({
    queryKey: ['notification-digest-settings'],
    queryFn: getDigestSettings,
  });

  const digestsQuery = useQuery({
    queryKey: ['notification-digests', page],
    queryFn: () => listDigests(page, 10),
  });

  useEffect(() => {
    if (!settingQuery.data) return;
    setFormState({
      enabled: settingQuery.data.enabled,
      frequency: settingQuery.data.frequency,
      deliveryHour: settingQuery.data.deliveryHour,
      deliveryDayOfWeek: settingQuery.data.deliveryDayOfWeek,
    });
  }, [settingQuery.data]);

  const saveSetting = useMutation({
    mutationFn: (payload: UpdateNotificationDigestSettingRequest) =>
      updateDigestSettings(payload),
    onSuccess: (updated) => {
      queryClient.setQueryData(['notification-digest-settings'], updated);
      toast.success('摘要设置已保存');
    },
    onError: (error: Error) => {
      toast.error(error.message || '保存摘要设置失败');
    },
  });

  const generateNow = useMutation({
    mutationFn: generateDigestNow,
    onSuccess: (res) => {
      if (!res.created && !res.digest) {
        toast.info('当前统计窗口内没有未读通知');
        return;
      }
      void queryClient.invalidateQueries({ queryKey: ['notification-digests'] });
      void queryClient.invalidateQueries({ queryKey: ['notifications'] });
      if (res.digest) {
        toast.success(
          res.created ? '已生成最新通知摘要' : '本小时摘要已生成，已为你打开',
        );
        navigate(`/notifications/digests/${res.digest.id}`);
      }
    },
    onError: (error: Error) => {
      toast.error(error.message || '生成摘要失败');
    },
  });

  return (
    <div className="mx-auto max-w-4xl">
      <div className="mb-5 flex flex-wrap items-center justify-between gap-3">
        <div className="flex items-center gap-3">
          <Link
            to="/notifications"
            className="inline-flex items-center gap-1 rounded-lg border border-slate-200 bg-white px-3 py-1.5 text-sm text-slate-600 hover:bg-slate-50 dark:border-slate-700 dark:bg-slate-900 dark:text-slate-300 dark:hover:bg-slate-800"
          >
            <ArrowLeft className="h-4 w-4" />
            返回通知
          </Link>
          <h1 className="text-xl font-semibold text-slate-900 dark:text-slate-100">
            通知摘要
          </h1>
        </div>

        <button
          type="button"
          onClick={() => generateNow.mutate()}
          disabled={generateNow.isPending}
          className="inline-flex items-center gap-1.5 rounded-lg bg-brand-600 px-4 py-2 text-sm font-medium text-white transition hover:bg-brand-700 disabled:opacity-50"
        >
          <Sparkles className="h-4 w-4" />
          {generateNow.isPending ? '生成中…' : '立即生成摘要'}
        </button>
      </div>

      {/* 摘要推送设置卡片 */}
      <section className="mb-6 rounded-xl border border-slate-200 bg-white dark:border-slate-800 dark:bg-slate-900">
        <button
          type="button"
          onClick={() => setSettingsExpanded((prev) => !prev)}
          className="flex w-full items-center justify-between p-5 text-left"
        >
          <div className="flex items-center gap-2">
            <CalendarClock className="h-4 w-4 text-brand-600 dark:text-brand-400" />
            <span className="text-sm font-semibold text-slate-900 dark:text-slate-100">
              摘要推送设置
            </span>
            {settingQuery.data && (
              <span className="rounded-full bg-slate-100 px-2 py-0.5 text-xs text-slate-500 dark:bg-slate-800 dark:text-slate-400">
                {settingQuery.data.enabled
                  ? settingQuery.data.frequency === 'DAILY'
                    ? '已开启 · 每日'
                    : '已开启 · 每周'
                  : '未开启'}
              </span>
            )}
          </div>
          {settingsExpanded ? (
            <ChevronUp className="h-4 w-4 text-slate-400" />
          ) : (
            <ChevronDown className="h-4 w-4 text-slate-400" />
          )}
        </button>

        {settingsExpanded && (
          <div className="border-t border-slate-100 p-5 dark:border-slate-800">
            {settingQuery.isLoading ? (
              <ListSkeleton rows={2} />
            ) : settingQuery.isError ? (
              <ErrorState
                message={
                  settingQuery.error instanceof Error
                    ? settingQuery.error.message
                    : '摘要设置加载失败'
                }
                onRetry={() => void settingQuery.refetch()}
              />
            ) : (
              <div className="space-y-4">
                <div className="flex items-center justify-between">
                  <div>
                    <div className="text-sm font-medium text-slate-800 dark:text-slate-200">
                      开启定时摘要
                    </div>
                    <p className="text-xs text-slate-400">
                      定期将未读通知按类型分组汇总，同时生成站内摘要记录
                    </p>
                  </div>
                  <button
                    type="button"
                    role="switch"
                    aria-checked={formState.enabled}
                    aria-label="开启定时摘要"
                    onClick={() =>
                      setFormState((prev) => ({
                        ...prev,
                        enabled: !prev.enabled,
                      }))
                    }
                    className={cn(
                      'relative inline-flex h-6 w-11 shrink-0 cursor-pointer items-center rounded-full transition-colors',
                      formState.enabled
                        ? 'bg-brand-600'
                        : 'bg-slate-200 dark:bg-slate-700',
                    )}
                  >
                    <span
                      className={cn(
                        'inline-block h-4 w-4 transform rounded-full bg-white shadow-xs transition-transform',
                        formState.enabled ? 'translate-x-6' : 'translate-x-1',
                      )}
                    />
                  </button>
                </div>

                <div className="grid gap-4 sm:grid-cols-3">
                  <div>
                    <label
                      htmlFor="digest-frequency"
                      className="block text-xs font-medium text-slate-600 dark:text-slate-300"
                    >
                      推送频率
                    </label>
                    <select
                      id="digest-frequency"
                      value={formState.frequency}
                      onChange={(e) =>
                        setFormState((prev) => ({
                          ...prev,
                          frequency: e.target.value as DigestFrequency,
                        }))
                      }
                      className="mt-1.5 w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm outline-none focus:border-brand-500 dark:border-slate-700 dark:bg-slate-800"
                    >
                      <option value="DAILY">每日（DAILY）</option>
                      <option value="WEEKLY">每周（WEEKLY）</option>
                    </select>
                  </div>

                  <div>
                    <label
                      htmlFor="digest-hour"
                      className="block text-xs font-medium text-slate-600 dark:text-slate-300"
                    >
                      生成时间（北京时间）
                    </label>
                    <select
                      id="digest-hour"
                      value={formState.deliveryHour}
                      onChange={(e) =>
                        setFormState((prev) => ({
                          ...prev,
                          deliveryHour: Number(e.target.value),
                        }))
                      }
                      className="mt-1.5 w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm outline-none focus:border-brand-500 dark:border-slate-700 dark:bg-slate-800"
                    >
                      {HOURS.map((h) => (
                        <option key={h.value} value={h.value}>
                          {h.label}
                        </option>
                      ))}
                    </select>
                  </div>

                  {formState.frequency === 'WEEKLY' && (
                    <div>
                      <label
                        htmlFor="digest-weekday"
                        className="block text-xs font-medium text-slate-600 dark:text-slate-300"
                      >
                        每周生成日
                      </label>
                      <select
                        id="digest-weekday"
                        value={formState.deliveryDayOfWeek}
                        onChange={(e) =>
                          setFormState((prev) => ({
                            ...prev,
                            deliveryDayOfWeek: Number(e.target.value),
                          }))
                        }
                        className="mt-1.5 w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm outline-none focus:border-brand-500 dark:border-slate-700 dark:bg-slate-800"
                      >
                        {WEEKDAYS.map((day) => (
                          <option key={day.value} value={day.value}>
                            {day.label}
                          </option>
                        ))}
                      </select>
                    </div>
                  )}
                </div>

                <div className="flex flex-wrap items-center justify-between gap-3 pt-1">
                  <span className="text-xs text-slate-400">
                    上次调度生成时间：
                    {settingQuery.data?.lastGeneratedAt
                      ? formatDateTime(settingQuery.data.lastGeneratedAt)
                      : '尚未生成'}
                  </span>
                  <button
                    type="button"
                    onClick={() => saveSetting.mutate(formState)}
                    disabled={saveSetting.isPending}
                    className="rounded-lg border border-slate-300 px-4 py-1.5 text-sm font-medium text-slate-700 transition hover:bg-slate-50 disabled:opacity-50 dark:border-slate-600 dark:text-slate-200 dark:hover:bg-slate-800"
                  >
                    {saveSetting.isPending ? '保存中…' : '保存摘要设置'}
                  </button>
                </div>
              </div>
            )}
          </div>
        )}
      </section>

      {/* 历史摘要列表 */}
      <h2 className="mb-3 text-base font-semibold text-slate-900 dark:text-slate-100">
        历史摘要记录
      </h2>

      {digestsQuery.isLoading ? (
        <ListSkeleton rows={4} />
      ) : digestsQuery.isError ? (
        <ErrorState
          message={
            digestsQuery.error instanceof Error
              ? digestsQuery.error.message
              : '摘要列表加载失败'
          }
          onRetry={() => void digestsQuery.refetch()}
        />
      ) : !digestsQuery.data || digestsQuery.data.list.length === 0 ? (
        <EmptyState
          icon={<FileText className="h-10 w-10 text-slate-300 dark:text-slate-600" />}
          title="暂无历史通知摘要"
          description="点击右上角「立即生成摘要」或开启定时摘要即可生成"
        />
      ) : (
        <div className="space-y-3">
          {digestsQuery.data.list.map((digest) => (
            <Link
              key={digest.id}
              to={`/notifications/digests/${digest.id}`}
              className="block rounded-xl border border-slate-200 bg-white p-4 transition hover:border-brand-300 dark:border-slate-800 dark:bg-slate-900 dark:hover:border-brand-700"
            >
              <div className="flex flex-wrap items-center justify-between gap-2">
                <div className="flex items-center gap-2">
                  <span
                    className={cn(
                      'rounded-full px-2.5 py-0.5 text-xs font-medium',
                      digest.frequency === 'WEEKLY'
                        ? 'bg-violet-50 text-violet-700 dark:bg-violet-950/60 dark:text-violet-300'
                        : 'bg-brand-50 text-brand-700 dark:bg-brand-950/60 dark:text-brand-300',
                    )}
                  >
                    {digest.frequency === 'WEEKLY' ? '每周摘要' : '每日摘要'}
                  </span>
                  <span className="text-sm font-medium text-slate-900 dark:text-slate-100">
                    {formatDateTime(digest.periodStart)} ~{' '}
                    {formatDateTime(digest.periodEnd)}
                  </span>
                </div>
                <time
                  dateTime={digest.createdAt}
                  className="text-xs text-slate-400"
                >
                  生成于 {formatDateTime(digest.createdAt)}
                </time>
              </div>
              <p className="mt-2 text-xs text-slate-500 dark:text-slate-400">
                共 {digest.notificationCount} 条未读通知 · {digest.actorCount}{' '}
                位相关用户 · {digest.groupCount} 个分组
              </p>
            </Link>
          ))}

          <Pagination
            page={digestsQuery.data.page}
            pageSize={digestsQuery.data.pageSize}
            total={digestsQuery.data.total}
            onChange={setPage}
            className="pt-4"
          />
        </div>
      )}
    </div>
  );
}
