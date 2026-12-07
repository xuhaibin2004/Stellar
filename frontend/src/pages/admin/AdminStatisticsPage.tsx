import { useState } from 'react';
import { Link } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import {
  Activity,
  AlertTriangle,
  ArrowRight,
  Ban,
  CheckSquare,
  Flag,
  Heart,
  HelpCircle,
  Mail,
  MessageSquareOff,
  RefreshCw,
  ShieldCheck,
  Users,
} from 'lucide-react';
import {
  getStatisticsAccount,
  getStatisticsEngagement,
  getStatisticsMail,
  getStatisticsModeration,
  getStatisticsOverview,
  getStatisticsQa,
  getStatisticsTrend,
} from '@/api/adminStats';
import {
  TrendChart,
  type TrendSeriesConfig,
} from '@/components/admin/TrendChart';
import { ErrorState, ListSkeleton } from '@/components/common/LoadingSkeleton';
import {
  EXPORT_STATS_STATUS_LABELS,
  MAIL_CATEGORY_LABELS,
  MAIL_OUTBOX_STATUS_META,
} from '@/utils/adminLabels';
import { cn } from '@/utils/cn';

type TrendGroup = 'content' | 'traffic' | 'engagement';

const TREND_SERIES_GROUPS: Record<
  TrendGroup,
  { label: string; series: TrendSeriesConfig[] }
> = {
  content: {
    label: '内容产出',
    series: [
      { key: 'posts', label: '发帖', color: '#4f46e5' },
      { key: 'questions', label: '提问', color: '#0ea5e9' },
      { key: 'answers', label: '回答', color: '#10b981' },
      { key: 'comments', label: '评论', color: '#f59e0b' },
    ],
  },
  traffic: {
    label: '流量与用户',
    series: [
      { key: 'visitors', label: '去重访客', color: '#6366f1' },
      { key: 'activeUsers', label: '活跃用户', color: '#14b8a6' },
      { key: 'newUsers', label: '新增用户', color: '#ec4899' },
    ],
  },
  engagement: {
    label: '互动与发信',
    series: [
      { key: 'votes', label: '投票次数', color: '#8b5cf6' },
      { key: 'emailsSent', label: '邮件送达', color: '#22c55e' },
    ],
  },
};

function fmtRate(value: number | null | undefined): string {
  if (value === null || value === undefined || Number.isNaN(value)) return '--';
  return `${value.toFixed(1)}%`;
}

function fmtNum(value: number | null | undefined, suffix = ''): string {
  if (value === null || value === undefined || Number.isNaN(value)) return '--';
  return `${value}${suffix}`;
}

/** 7 维站点数据统计看板（仅 ADMIN 可见）。 */
export function AdminStatisticsPage() {
  const [trendDays, setTrendDays] = useState<7 | 30 | 90>(30);
  const [trendGroup, setTrendGroup] = useState<TrendGroup>('content');

  const overview = useQuery({
    queryKey: ['admin-stats', 'overview'],
    queryFn: getStatisticsOverview,
  });

  const trend = useQuery({
    queryKey: ['admin-stats', 'trend', trendDays],
    queryFn: () => getStatisticsTrend(trendDays),
  });

  const qa = useQuery({
    queryKey: ['admin-stats', 'qa'],
    queryFn: getStatisticsQa,
  });

  const moderation = useQuery({
    queryKey: ['admin-stats', 'moderation'],
    queryFn: getStatisticsModeration,
  });

  const mail = useQuery({
    queryKey: ['admin-stats', 'mail'],
    queryFn: getStatisticsMail,
  });

  const account = useQuery({
    queryKey: ['admin-stats', 'account'],
    queryFn: getStatisticsAccount,
  });

  const engagement = useQuery({
    queryKey: ['admin-stats', 'engagement'],
    queryFn: getStatisticsEngagement,
  });

  const refreshAll = () => {
    void overview.refetch();
    void trend.refetch();
    void qa.refetch();
    void moderation.refetch();
    void mail.refetch();
    void account.refetch();
    void engagement.refetch();
  };

  if (overview.isLoading && !overview.data) {
    return <ListSkeleton rows={6} />;
  }

  if (overview.isError) {
    return (
      <ErrorState
        message={
          overview.error instanceof Error
            ? overview.error.message
            : '统计数据加载失败'
        }
        onRetry={refreshAll}
      />
    );
  }

  const ov = overview.data;
  const mailByStatusEntries = Object.entries(mail.data?.byStatus ?? {});
  const mailStatusTotal = mailByStatusEntries.reduce(
    (sum, [, val]) => sum + val,
    0,
  );

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="text-xl font-semibold text-slate-900 dark:text-slate-100">
            数据统计看板
          </h1>
          <p className="mt-1 text-xs text-slate-500 dark:text-slate-400">
            全站内容、风控治理、邮件投递与账号生命周期只读汇总（零 PII 暴露）
          </p>
        </div>
        <button
          type="button"
          onClick={refreshAll}
          className="inline-flex items-center gap-1.5 rounded-lg border border-slate-300 bg-white px-3 py-1.5 text-sm font-medium text-slate-700 hover:bg-slate-50 dark:border-slate-700 dark:bg-slate-900 dark:text-slate-200 dark:hover:bg-slate-800"
        >
          <RefreshCw className="h-4 w-4" />
          刷新看板
        </button>
      </div>

      {/* 1. 总量 KPI + 风控待办快捷卡 */}
      {ov && (
        <div className="space-y-3">
          <div className="grid grid-cols-2 gap-3 sm:grid-cols-5">
            {[
              { label: '注册用户', value: ov.users },
              { label: '已发布帖子', value: ov.posts },
              { label: '已发布问题', value: ov.questions },
              { label: '已发布回答', value: ov.answers },
              { label: '累计评论', value: ov.comments },
            ].map((item) => (
              <div
                key={item.label}
                className="rounded-xl border border-slate-200 bg-white p-4 dark:border-slate-800 dark:bg-slate-900"
              >
                <p className="text-xs text-slate-500 dark:text-slate-400">
                  {item.label}
                </p>
                <p className="mt-1 text-2xl font-bold text-slate-900 dark:text-slate-100">
                  {item.value.toLocaleString()}
                </p>
              </div>
            ))}
          </div>

          <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
            <Link
              to="/admin/reports"
              className="group flex items-center justify-between rounded-xl border border-amber-200 bg-amber-50/70 p-4 transition hover:border-amber-300 dark:border-amber-900/50 dark:bg-amber-950/30"
            >
              <div>
                <p className="flex items-center gap-1.5 text-xs font-medium text-amber-800 dark:text-amber-300">
                  <Flag className="h-3.5 w-3.5" />
                  待处理举报
                </p>
                <p className="mt-1 text-2xl font-bold text-amber-900 dark:text-amber-200">
                  {ov.pendingReports}
                </p>
              </div>
              <ArrowRight className="h-4 w-4 text-amber-600 transition group-hover:translate-x-0.5" />
            </Link>

            <Link
              to="/admin/reviews"
              className="group flex items-center justify-between rounded-xl border border-sky-200 bg-sky-50/70 p-4 transition hover:border-sky-300 dark:border-sky-900/50 dark:bg-sky-950/30"
            >
              <div>
                <p className="flex items-center gap-1.5 text-xs font-medium text-sky-800 dark:text-sky-300">
                  <CheckSquare className="h-3.5 w-3.5" />
                  待审内容队列
                </p>
                <p className="mt-1 text-2xl font-bold text-sky-900 dark:text-sky-200">
                  {ov.pendingReviews}
                </p>
              </div>
              <ArrowRight className="h-4 w-4 text-sky-600 transition group-hover:translate-x-0.5" />
            </Link>

            <Link
              to="/admin/users?status=BANNED"
              className="group flex items-center justify-between rounded-xl border border-rose-200 bg-rose-50/70 p-4 transition hover:border-rose-300 dark:border-rose-900/50 dark:bg-rose-950/30"
            >
              <div>
                <p className="flex items-center gap-1.5 text-xs font-medium text-rose-800 dark:text-rose-300">
                  <Ban className="h-3.5 w-3.5" />
                  封禁中账号
                </p>
                <p className="mt-1 text-2xl font-bold text-rose-900 dark:text-rose-200">
                  {ov.bannedUsers}
                </p>
              </div>
              <ArrowRight className="h-4 w-4 text-rose-600 transition group-hover:translate-x-0.5" />
            </Link>

            <Link
              to="/admin/users?status=ACTIVE&notice=muted"
              className="group flex items-center justify-between rounded-xl border border-slate-200 bg-white p-4 transition hover:border-slate-300 dark:border-slate-800 dark:bg-slate-900"
            >
              <div>
                <p className="flex items-center gap-1.5 text-xs font-medium text-slate-600 dark:text-slate-300">
                  <MessageSquareOff className="h-3.5 w-3.5" />
                  禁言中账号
                </p>
                <p className="mt-1 text-2xl font-bold text-slate-900 dark:text-slate-100">
                  {ov.mutedUsers}
                </p>
              </div>
              <ArrowRight className="h-4 w-4 text-slate-400 transition group-hover:translate-x-0.5" />
            </Link>
          </div>
        </div>
      )}

      {/* 2. 核心按日趋势图 */}
      <section className="rounded-xl border border-slate-200 bg-white p-5 dark:border-slate-800 dark:bg-slate-900">
        <div className="mb-4 flex flex-wrap items-center justify-between gap-3">
          <div className="flex items-center gap-2">
            <Activity className="h-4 w-4 text-brand-600 dark:text-brand-400" />
            <h2 className="text-base font-semibold text-slate-900 dark:text-slate-100">
              近 {trendDays} 天运营趋势
            </h2>
          </div>

          <div className="flex flex-wrap items-center gap-2">
            <div className="flex rounded-lg bg-slate-100 p-0.5 dark:bg-slate-800">
              {(Object.keys(TREND_SERIES_GROUPS) as TrendGroup[]).map((key) => (
                <button
                  key={key}
                  type="button"
                  onClick={() => setTrendGroup(key)}
                  className={cn(
                    'rounded-md px-2.5 py-1 text-xs font-medium transition',
                    trendGroup === key
                      ? 'bg-white text-slate-900 shadow-xs dark:bg-slate-900 dark:text-slate-100'
                      : 'text-slate-500 hover:text-slate-800 dark:text-slate-400',
                  )}
                >
                  {TREND_SERIES_GROUPS[key].label}
                </button>
              ))}
            </div>

            <div className="flex rounded-lg bg-slate-100 p-0.5 dark:bg-slate-800">
              {([7, 30, 90] as const).map((days) => (
                <button
                  key={days}
                  type="button"
                  onClick={() => setTrendDays(days)}
                  className={cn(
                    'rounded-md px-2.5 py-1 text-xs font-medium transition',
                    trendDays === days
                      ? 'bg-white text-slate-900 shadow-xs dark:bg-slate-900 dark:text-slate-100'
                      : 'text-slate-500 hover:text-slate-800 dark:text-slate-400',
                  )}
                >
                  {days} 天
                </button>
              ))}
            </div>
          </div>
        </div>

        {trend.isLoading ? (
          <ListSkeleton rows={3} />
        ) : trend.isError ? (
          <p className="py-10 text-center text-sm text-rose-500">
            趋势数据加载失败
          </p>
        ) : (
          <TrendChart
            data={trend.data ?? []}
            series={TREND_SERIES_GROUPS[trendGroup].series}
          />
        )}
      </section>

      {/* 3. 分域明细卡片（2×2） */}
      <div className="grid gap-6 lg:grid-cols-2">
        {/* 问答质量 */}
        <section className="rounded-xl border border-slate-200 bg-white p-5 dark:border-slate-800 dark:bg-slate-900">
          <h2 className="mb-4 flex items-center gap-2 text-base font-semibold text-slate-900 dark:text-slate-100">
            <HelpCircle className="h-4 w-4 text-sky-600 dark:text-sky-400" />
            问答质量
          </h2>
          {qa.data ? (
            <div className="grid grid-cols-2 gap-3 text-sm sm:grid-cols-4">
              <StatMini label="已发布问题" value={qa.data.total} />
              <StatMini label="有回答问题" value={qa.data.answered} />
              <StatMini label="已解决问题" value={qa.data.solved} />
              <StatMini label="有效回答总数" value={qa.data.answerTotal} />
              <StatMini
                label="回答覆盖率"
                value={fmtRate(qa.data.answerRate)}
              />
              <StatMini label="问题解决率" value={fmtRate(qa.data.solvedRate)} />
              <StatMini
                label="平均每问回答"
                value={qa.data.avgAnswersPerQuestion.toFixed(1)}
              />
              <StatMini
                label="平均首答时长"
                value={fmtNum(qa.data.avgFirstAnswerMinutes, ' 分钟')}
              />
            </div>
          ) : (
            <ListSkeleton rows={2} />
          )}
        </section>

        {/* 治理与风控 */}
        <section className="rounded-xl border border-slate-200 bg-white p-5 dark:border-slate-800 dark:bg-slate-900">
          <h2 className="mb-4 flex items-center gap-2 text-base font-semibold text-slate-900 dark:text-slate-100">
            <AlertTriangle className="h-4 w-4 text-amber-600 dark:text-amber-400" />
            治理与风控
          </h2>
          {moderation.data ? (
            <div className="grid grid-cols-2 gap-3 text-sm sm:grid-cols-4">
              <StatMini label="历史举报总数" value={moderation.data.reportsTotal} />
              <StatMini label="待处理举报" value={moderation.data.pending} />
              <StatMini label="已受理" value={moderation.data.accepted} />
              <StatMini label="已驳回" value={moderation.data.rejected} />
              <StatMini
                label="近 7 天治理动作"
                value={moderation.data.actionsLast7d}
              />
              <StatMini
                label="当前生效封禁"
                value={moderation.data.activeBans}
              />
              <StatMini
                label="当前生效禁言"
                value={moderation.data.activeMutes}
              />
            </div>
          ) : (
            <ListSkeleton rows={2} />
          )}
        </section>

        {/* 邮件投递健康度 */}
        <section className="rounded-xl border border-slate-200 bg-white p-5 dark:border-slate-800 dark:bg-slate-900">
          <div className="mb-4 flex items-center justify-between">
            <h2 className="flex items-center gap-2 text-base font-semibold text-slate-900 dark:text-slate-100">
              <Mail className="h-4 w-4 text-emerald-600 dark:text-emerald-400" />
              邮件投递健康度
            </h2>
            {mail.data && (
              <span className="text-xs font-medium text-slate-500 dark:text-slate-400">
                近 7 天成功率：{fmtRate(mail.data.successRate)}
              </span>
            )}
          </div>
          {mail.data ? (
            <div className="space-y-4">
              <div className="grid grid-cols-2 gap-3 text-sm sm:grid-cols-3">
                <StatMini label="近 7 天送达" value={mail.data.sentLast7d} />
                <StatMini label="近 7 天失败" value={mail.data.failedLast7d} />
                <StatMini label="近 7 天跳过" value={mail.data.skippedLast7d} />
                <StatMini label="永久硬退信" value={mail.data.hardBounces} />
                <StatMini label="抑制列表数" value={mail.data.suppressions} />
                <StatMini
                  label="平均投递尝试"
                  value={
                    mail.data.avgAttemptsSent !== null
                      ? mail.data.avgAttemptsSent.toFixed(1)
                      : '--'
                  }
                />
              </div>

              {/* 五态比例条 */}
              <div>
                <p className="mb-1.5 text-xs font-medium text-slate-600 dark:text-slate-300">
                  Outbox 五态分布（共 {mailStatusTotal} 条）
                </p>
                <div className="flex h-2.5 w-full overflow-hidden rounded-full bg-slate-100 dark:bg-slate-800">
                  {mailByStatusEntries.map(([key, val]) => {
                    if (val <= 0 || mailStatusTotal <= 0) return null;
                    const meta = MAIL_OUTBOX_STATUS_META[key];
                    return (
                      <div
                        key={key}
                        title={`${meta?.label ?? key}: ${val}`}
                        className={meta?.barClass ?? 'bg-slate-400'}
                        style={{ width: `${(val / mailStatusTotal) * 100}%` }}
                      />
                    );
                  })}
                </div>
                <div className="mt-2 flex flex-wrap gap-2">
                  {mailByStatusEntries.map(([key, val]) => {
                    const meta = MAIL_OUTBOX_STATUS_META[key];
                    return (
                      <span
                        key={key}
                        className={cn(
                          'rounded-full px-2 py-0.5 text-[11px] font-medium',
                          meta?.badgeClass ??
                            'bg-slate-100 text-slate-600 dark:bg-slate-800 dark:text-slate-300',
                        )}
                      >
                        {meta?.label ?? key}：{val}
                      </span>
                    );
                  })}
                </div>
              </div>

              {/* 类别分布 */}
              <div>
                <p className="mb-1.5 text-xs font-medium text-slate-600 dark:text-slate-300">
                  发信类别分布
                </p>
                <div className="flex flex-wrap gap-2">
                  {Object.entries(mail.data.byCategory).map(([cat, count]) => (
                    <span
                      key={cat}
                      className="rounded-lg border border-slate-200 px-2 py-1 text-xs text-slate-600 dark:border-slate-700 dark:text-slate-300"
                    >
                      {MAIL_CATEGORY_LABELS[cat] ?? cat}：{count}
                    </span>
                  ))}
                </div>
              </div>
            </div>
          ) : (
            <ListSkeleton rows={3} />
          )}
        </section>

        {/* 账号安全与互动快照 */}
        <section className="rounded-xl border border-slate-200 bg-white p-5 dark:border-slate-800 dark:bg-slate-900">
          <h2 className="mb-4 flex items-center gap-2 text-base font-semibold text-slate-900 dark:text-slate-100">
            <ShieldCheck className="h-4 w-4 text-violet-600 dark:text-violet-400" />
            账号生命周期与互动快照
          </h2>

          <div className="space-y-4">
            {account.data ? (
              <div>
                <p className="mb-2 flex items-center gap-1.5 text-xs font-medium text-slate-500 dark:text-slate-400">
                  <Users className="h-3.5 w-3.5" />
                  账号与安全态势
                </p>
                <div className="grid grid-cols-2 gap-3 text-sm sm:grid-cols-4">
                  <StatMini label="有效用户" value={account.data.usersTotal} />
                  <StatMini label="已注销用户" value={account.data.usersDeleted} />
                  <StatMini
                    label="待确认注销"
                    value={account.data.pendingDeletions}
                  />
                  <StatMini
                    label="邮箱验证率"
                    value={fmtRate(account.data.emailVerifiedRate)}
                  />
                  <StatMini
                    label="启用两步验证"
                    value={account.data.twoFactorEnabled}
                  />
                  <StatMini label="导出任务数" value={account.data.exportsTotal} />
                  <StatMini
                    label="近 7 天导出"
                    value={account.data.exportsLast7d}
                  />
                </div>
                <div className="mt-2 flex flex-wrap gap-2">
                  {Object.entries(account.data.exportsByStatus).map(
                    ([st, cnt]) => (
                      <span
                        key={st}
                        className="rounded bg-slate-100 px-2 py-0.5 text-[11px] text-slate-600 dark:bg-slate-800 dark:text-slate-300"
                      >
                        导出{EXPORT_STATS_STATUS_LABELS[st] ?? st}：{cnt}
                      </span>
                    ),
                  )}
                </div>
              </div>
            ) : (
              <ListSkeleton rows={2} />
            )}

            {engagement.data ? (
              <div className="border-t border-slate-100 pt-4 dark:border-slate-800">
                <p className="mb-2 flex items-center gap-1.5 text-xs font-medium text-slate-500 dark:text-slate-400">
                  <Heart className="h-3.5 w-3.5" />
                  互动与投票快照
                </p>
                <div className="grid grid-cols-2 gap-3 text-sm sm:grid-cols-3">
                  <StatMini
                    label="累计投票（近7天）"
                    value={`${engagement.data.votesTotal} (${engagement.data.votesLast7d})`}
                  />
                  <StatMini
                    label="帖子点赞（近7天）"
                    value={`${engagement.data.likes} (${engagement.data.likesLast7d})`}
                  />
                  <StatMini
                    label="帖子收藏（近7天）"
                    value={`${engagement.data.favorites} (${engagement.data.favoritesLast7d})`}
                  />
                </div>
                <p className="mt-2 text-xs text-slate-500 dark:text-slate-400">
                  投票构成：回答 {engagement.data.answerVotes} · 帖子评论{' '}
                  {engagement.data.postCommentVotes} · 问题评论{' '}
                  {engagement.data.questionCommentVotes} · 回答评论{' '}
                  {engagement.data.answerCommentVotes}
                </p>
              </div>
            ) : null}
          </div>
        </section>
      </div>
    </div>
  );
}

function StatMini({ label, value }: { label: string; value: string | number }) {
  return (
    <div className="rounded-lg bg-slate-50 p-2.5 dark:bg-slate-800/60">
      <p className="truncate text-[11px] text-slate-500 dark:text-slate-400">
        {label}
      </p>
      <p className="mt-0.5 text-base font-semibold text-slate-900 dark:text-slate-100">
        {value}
      </p>
    </div>
  );
}
