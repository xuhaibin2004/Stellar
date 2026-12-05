import { useState } from 'react';
import { Link } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { Search, Tag as TagIcon } from 'lucide-react';
import { listFollowingTags, listTags } from '@/api/board';
import { ListSkeleton } from '@/components/common/LoadingSkeleton';
import { EmptyState } from '@/components/common/EmptyState';
import { useAuthStore } from '@/stores/authStore';
import { cn } from '@/utils/cn';

type Tab = 'all' | 'following';

/** 标签发现页：/tags */
export function TagListPage() {
  const isLoggedIn = Boolean(useAuthStore((state) => state.accessToken));
  const [tab, setTab] = useState<Tab>('all');
  const [keyword, setKeyword] = useState('');

  const all = useQuery({
    queryKey: ['tags', keyword],
    queryFn: () => listTags(50, keyword || undefined),
    enabled: tab === 'all',
    staleTime: 60_000,
  });

  const following = useQuery({
    queryKey: ['tags-following'],
    queryFn: listFollowingTags,
    enabled: tab === 'following' && isLoggedIn,
  });

  const active = tab === 'all' ? all : following;
  const list = (active.data ?? []).filter((tag) => tag.active);

  return (
    <div>
      <h1 className="mb-4 text-xl font-semibold text-slate-900 dark:text-slate-100">
        标签
      </h1>

      <div className="mb-4 flex flex-wrap items-center gap-3">
        {/* Tab */}
        <div className="flex items-center gap-1 rounded-xl border border-slate-200 bg-white p-1 dark:border-slate-800 dark:bg-slate-900">
          <button
            type="button"
            onClick={() => setTab('all')}
            className={cn(
              'rounded-lg px-3 py-1.5 text-sm font-medium transition',
              tab === 'all'
                ? 'bg-brand-600 text-white'
                : 'text-slate-600 hover:bg-slate-100 dark:text-slate-300 dark:hover:bg-slate-800',
            )}
          >
            全部标签
          </button>
          {isLoggedIn && (
            <button
              type="button"
              onClick={() => setTab('following')}
              className={cn(
                'rounded-lg px-3 py-1.5 text-sm font-medium transition',
                tab === 'following'
                  ? 'bg-brand-600 text-white'
                  : 'text-slate-600 hover:bg-slate-100 dark:text-slate-300 dark:hover:bg-slate-800',
              )}
            >
              我关注的
            </button>
          )}
        </div>

        {/* 搜索 */}
        {tab === 'all' && (
          <div className="relative flex-1 sm:max-w-xs">
            <Search className="pointer-events-none absolute top-1/2 left-3 h-4 w-4 -translate-y-1/2 text-slate-400" />
            <input
              type="search"
              value={keyword}
              onChange={(event) => setKeyword(event.target.value)}
              placeholder="搜索标签…"
              className="w-full rounded-lg border border-slate-200 bg-white py-1.5 pr-3 pl-9 text-sm outline-none focus:border-brand-500 dark:border-slate-700 dark:bg-slate-900"
            />
          </div>
        )}
      </div>

      {active.isLoading ? (
        <ListSkeleton rows={3} />
      ) : list.length === 0 ? (
        <EmptyState
          icon={<TagIcon className="h-8 w-8" />}
          title={tab === 'following' ? '还没有关注任何标签' : '没有找到标签'}
          description={
            tab === 'following' ? '去发现感兴趣的标签并关注' : '换个关键词试试'
          }
        />
      ) : (
        <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-3">
          {list.map((tag) => (
            <Link
              key={tag.id}
              to={`/tags/${tag.id}`}
              className="rounded-xl border border-slate-200 bg-white p-4 transition hover:border-brand-300 dark:border-slate-800 dark:bg-slate-900 dark:hover:border-brand-700"
            >
              <div className="flex items-center justify-between">
                <h2 className="font-medium text-slate-900 dark:text-slate-100">
                  {tag.name}
                </h2>
                {tag.following && (
                  <span className="rounded-full bg-brand-50 px-2 py-0.5 text-xs font-medium text-brand-700 dark:bg-brand-950/60 dark:text-brand-300">
                    已关注
                  </span>
                )}
              </div>
              {tag.description && (
                <p className="mt-1.5 line-clamp-2 text-sm text-slate-500 dark:text-slate-400">
                  {tag.description}
                </p>
              )}
              <div className="mt-3 flex gap-3 text-xs text-slate-400">
                <span>{tag.postCount} 帖子</span>
                <span>{tag.questionCount} 问题</span>
                <span>{tag.followerCount} 关注</span>
              </div>
            </Link>
          ))}
        </div>
      )}
    </div>
  );
}
