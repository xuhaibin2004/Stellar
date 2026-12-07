import { Link, useSearchParams } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { Award, CheckCircle2, FileText, HelpCircle, Medal, Trophy } from 'lucide-react';
import { getLeaderboard } from '@/api/growth';
import { Avatar } from '@/components/content/PostCard';
import { EmptyState } from '@/components/common/EmptyState';
import { ErrorState, ListSkeleton } from '@/components/common/LoadingSkeleton';
import type { LeaderboardType } from '@/types/growth';
import { cn } from '@/utils/cn';

const LEADERBOARD_TABS: {
  type: LeaderboardType;
  label: string;
  unit: string;
  icon: typeof Trophy;
}[] = [
  { type: 'reputation', label: '声望榜', unit: '声望', icon: Award },
  { type: 'posts', label: '发帖榜', unit: '篇帖子', icon: FileText },
  { type: 'answers', label: '回答榜', unit: '个回答', icon: HelpCircle },
  { type: 'accepted', label: '采纳榜', unit: '次采纳', icon: CheckCircle2 },
];

const ROLE_LABEL: Record<string, string> = {
  USER: '成员',
  MODERATOR: '版主',
  ADMIN: '管理员',
};

function isValidType(raw: string | null): raw is LeaderboardType {
  return (
    raw === 'reputation' ||
    raw === 'posts' ||
    raw === 'answers' ||
    raw === 'accepted'
  );
}

const PODIUM_STYLE: Record<number, { border: string; badge: string; label: string }> = {
  1: {
    border:
      'border-amber-300 bg-gradient-to-b from-amber-50/80 to-white dark:border-amber-700/70 dark:from-amber-950/30 dark:to-slate-900',
    badge: 'bg-amber-500 text-white',
    label: '第 1 名',
  },
  2: {
    border:
      'border-slate-300 bg-gradient-to-b from-slate-50 to-white dark:border-slate-600 dark:from-slate-800/40 dark:to-slate-900',
    badge: 'bg-slate-500 text-white',
    label: '第 2 名',
  },
  3: {
    border:
      'border-orange-300 bg-gradient-to-b from-orange-50/70 to-white dark:border-orange-800/70 dark:from-orange-950/25 dark:to-slate-900',
    badge: 'bg-orange-500 text-white',
    label: '第 3 名',
  },
};

/** 社区排行榜页：/leaderboard（公开可访问）。 */
export function LeaderboardPage() {
  const [searchParams, setSearchParams] = useSearchParams();
  const rawType = searchParams.get('type');
  const activeType: LeaderboardType = isValidType(rawType)
    ? rawType
    : 'reputation';

  const activeMeta =
    LEADERBOARD_TABS.find((t) => t.type === activeType) ?? LEADERBOARD_TABS[0];

  const query = useQuery({
    queryKey: ['leaderboard', activeType],
    queryFn: () => getLeaderboard(activeType, 50),
  });

  const handleSelectType = (nextType: LeaderboardType) => {
    setSearchParams({ type: nextType });
  };

  const items = query.data?.items ?? [];
  const topThree = items.slice(0, 3);
  const rest = items.slice(3);

  return (
    <div className="mx-auto max-w-5xl">
      <div className="mb-6 flex flex-wrap items-center justify-between gap-3">
        <div className="flex items-center gap-3">
          <span className="flex h-10 w-10 items-center justify-center rounded-xl bg-brand-100 text-brand-600 dark:bg-brand-950 dark:text-brand-300">
            <Trophy className="h-5 w-5" />
          </span>
          <div>
            <h1 className="text-xl font-semibold text-slate-900 dark:text-slate-100">
              社区排行榜
            </h1>
            <p className="text-xs text-slate-500 dark:text-slate-400">
              总榜 · 前 50 名社区贡献者
            </p>
          </div>
        </div>
      </div>

      {/* 4 维度 Tabs */}
      <div className="mb-6 flex items-center gap-1 overflow-x-auto rounded-xl border border-slate-200 bg-white p-1 dark:border-slate-800 dark:bg-slate-900">
        {LEADERBOARD_TABS.map((tab) => {
          const Icon = tab.icon;
          const active = tab.type === activeType;
          return (
            <button
              key={tab.type}
              type="button"
              onClick={() => handleSelectType(tab.type)}
              className={cn(
                'inline-flex shrink-0 items-center gap-1.5 rounded-lg px-4 py-2 text-sm font-medium transition',
                active
                  ? 'bg-brand-600 text-white'
                  : 'text-slate-600 hover:bg-slate-100 dark:text-slate-300 dark:hover:bg-slate-800',
              )}
            >
              <Icon className="h-4 w-4" />
              {tab.label}
            </button>
          );
        })}
      </div>

      {query.isLoading ? (
        <ListSkeleton rows={6} />
      ) : query.isError ? (
        <ErrorState
          message={
            query.error instanceof Error
              ? query.error.message
              : '排行榜加载失败'
          }
          onRetry={() => void query.refetch()}
        />
      ) : items.length === 0 ? (
        <EmptyState title="该榜单暂无上榜数据" />
      ) : (
        <div className="space-y-6">
          {/* Top 3 领奖台卡片 */}
          <div className="grid gap-4 md:grid-cols-3">
            {topThree.map((item) => {
              const podium = PODIUM_STYLE[item.rank] ?? PODIUM_STYLE[3];
              return (
                <Link
                  key={item.userId}
                  to={`/users/${item.userId}`}
                  className={cn(
                    'flex flex-col items-center rounded-xl border p-5 text-center transition hover:shadow-sm',
                    podium.border,
                  )}
                >
                  <span
                    className={cn(
                      'mb-3 inline-flex items-center gap-1 rounded-full px-2.5 py-0.5 text-xs font-semibold',
                      podium.badge,
                    )}
                  >
                    <Medal className="h-3.5 w-3.5" />
                    {podium.label}
                  </span>

                  <Avatar
                    nickname={item.nickname}
                    avatarUrl={item.avatarUrl}
                    size="lg"
                  />

                  <div className="mt-3 flex items-center gap-1.5">
                    <span className="text-base font-semibold text-slate-900 dark:text-slate-100">
                      {item.nickname}
                    </span>
                    {item.role !== 'USER' && (
                      <span className="rounded-full bg-slate-100 px-2 py-0.5 text-[11px] font-medium text-slate-600 dark:bg-slate-800 dark:text-slate-300">
                        {ROLE_LABEL[item.role] ?? item.role}
                      </span>
                    )}
                  </div>

                  <span className="mt-1 text-xs text-slate-500 dark:text-slate-400">
                    Lv.{item.level} {item.levelName}
                  </span>

                  <div className="mt-3 text-lg font-bold text-brand-600 dark:text-brand-400">
                    {item.value}{' '}
                    <span className="text-xs font-normal text-slate-500">
                      {activeMeta.unit}
                    </span>
                  </div>
                </Link>
              );
            })}
          </div>

          {/* 第 4–50 名紧凑榜单 */}
          {rest.length > 0 && (
            <div className="divide-y divide-slate-100 overflow-hidden rounded-xl border border-slate-200 bg-white dark:divide-slate-800 dark:border-slate-800 dark:bg-slate-900">
              {rest.map((item) => (
                <Link
                  key={item.userId}
                  to={`/users/${item.userId}`}
                  className="flex items-center gap-3 px-4 py-3 transition hover:bg-slate-50 dark:hover:bg-slate-800/60"
                >
                  <span className="w-8 shrink-0 text-center text-sm font-semibold text-slate-400">
                    {item.rank}
                  </span>
                  <Avatar
                    nickname={item.nickname}
                    avatarUrl={item.avatarUrl}
                    size="sm"
                  />
                  <div className="min-w-0 flex-1">
                    <div className="flex items-center gap-2">
                      <span className="truncate text-sm font-medium text-slate-900 dark:text-slate-100">
                        {item.nickname}
                      </span>
                      {item.role !== 'USER' && (
                        <span className="rounded-full bg-slate-100 px-2 py-0.5 text-[11px] text-slate-600 dark:bg-slate-800 dark:text-slate-300">
                          {ROLE_LABEL[item.role] ?? item.role}
                        </span>
                      )}
                      <span className="rounded-md bg-brand-50 px-1.5 py-0.5 text-[11px] font-medium text-brand-700 dark:bg-brand-950/60 dark:text-brand-300">
                        Lv.{item.level} {item.levelName}
                      </span>
                    </div>
                  </div>
                  <div className="shrink-0 text-sm font-semibold text-slate-900 dark:text-slate-100">
                    {item.value}{' '}
                    <span className="text-xs font-normal text-slate-400">
                      {activeMeta.unit}
                    </span>
                  </div>
                </Link>
              ))}
            </div>
          )}
        </div>
      )}
    </div>
  );
}
