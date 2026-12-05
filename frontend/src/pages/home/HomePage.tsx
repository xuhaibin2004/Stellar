import { useState } from 'react';
import { Link } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { Flame, HelpCircle, PenSquare, Sparkles, Tag as TagIcon } from 'lucide-react';
import { listPosts, listRecommendedPosts } from '@/api/post';
import { listBoards, listTags } from '@/api/board';
import { listLatestAnnouncements } from '@/api/announcement';
import { PostCard } from '@/components/content/PostCard';
import { TagBadge } from '@/components/content/TagBadge';
import { ListSkeleton } from '@/components/common/LoadingSkeleton';
import { EmptyState } from '@/components/common/EmptyState';
import { Pagination } from '@/components/content/Pagination';
import { useAuthStore } from '@/stores/authStore';
import { cn } from '@/utils/cn';
import { formatDate } from '@/utils/format';

type FeedTab = 'recommend' | 'latest' | 'hot' | 'following' | 'followingTags';

const TABS: { value: FeedTab; label: string; icon?: typeof Sparkles; authOnly?: boolean }[] = [
  { value: 'recommend', label: '推荐', icon: Sparkles },
  { value: 'latest', label: '最新' },
  { value: 'hot', label: '热门', icon: Flame },
  { value: 'following', label: '关注的人', authOnly: true },
  { value: 'followingTags', label: '关注的标签', authOnly: true },
];

/** 首页发现流：推荐 / 最新 / 热门 / 关注 Tab + 侧边栏。 */
export function HomePage() {
  const isLoggedIn = Boolean(useAuthStore((state) => state.accessToken));
  const [tab, setTab] = useState<FeedTab>('recommend');
  const [page, setPage] = useState(1);

  const visibleTabs = TABS.filter((t) => !t.authOnly || isLoggedIn);

  const feed = useQuery({
    queryKey: ['home-feed', tab, page],
    queryFn: () => {
      if (tab === 'recommend') return listRecommendedPosts(page, 10);
      if (tab === 'latest') return listPosts({ sort: 'latest', page, pageSize: 10 });
      if (tab === 'hot') return listPosts({ sort: 'hot', page, pageSize: 10 });
      if (tab === 'following')
        return listPosts({ following: true, page, pageSize: 10 });
      return listPosts({ followingTags: true, page, pageSize: 10 });
    },
    staleTime: 30_000,
  });

  const boards = useQuery({
    queryKey: ['boards'],
    queryFn: listBoards,
    staleTime: 5 * 60_000,
  });

  const tags = useQuery({
    queryKey: ['tags-hot'],
    queryFn: () => listTags(20),
    staleTime: 5 * 60_000,
  });

  const announcements = useQuery({
    queryKey: ['announcements-latest'],
    queryFn: () => listLatestAnnouncements(3),
    staleTime: 60_000,
  });

  const list = feed.data?.list ?? [];

  return (
    <div className="grid gap-6 lg:grid-cols-[1fr_280px]">
      {/* 主内容流 */}
      <div className="min-w-0">
        {/* Tab 切换 */}
        <div className="mb-4 flex items-center gap-1 overflow-x-auto rounded-xl border border-slate-200 bg-white p-1 dark:border-slate-800 dark:bg-slate-900">
          {visibleTabs.map((item) => {
            const Icon = item.icon;
            const active = tab === item.value;
            return (
              <button
                key={item.value}
                type="button"
                onClick={() => {
                  setTab(item.value);
                  setPage(1);
                }}
                className={cn(
                  'inline-flex shrink-0 items-center gap-1.5 rounded-lg px-3 py-1.5 text-sm font-medium transition',
                  active
                    ? 'bg-brand-600 text-white'
                    : 'text-slate-600 hover:bg-slate-100 dark:text-slate-300 dark:hover:bg-slate-800',
                )}
              >
                {Icon && <Icon className="h-4 w-4" />}
                {item.label}
              </button>
            );
          })}
        </div>

        {/* 列表 */}
        {feed.isLoading ? (
          <ListSkeleton rows={4} />
        ) : feed.isError ? (
          <p className="text-sm text-rose-600 dark:text-rose-400">
            {feed.error instanceof Error ? feed.error.message : '加载失败'}
          </p>
        ) : list.length === 0 ? (
          <EmptyState
            icon={<PenSquare className="h-8 w-8" />}
            title={
              tab === 'following' || tab === 'followingTags'
                ? '还没有关注动态'
                : '还没有帖子'
            }
            description={
              tab === 'following' || tab === 'followingTags'
                ? '去发现感兴趣的人或标签吧'
                : '成为第一个发帖的人'
            }
            action={
              tab === 'following' || tab === 'followingTags'
                ? { label: '去发现', to: '/tags' }
                : { label: '去发第一篇帖子', to: '/posts/new' }
            }
          />
        ) : (
          <div className="space-y-3">
            {list.map((post) => (
              <PostCard key={post.id} post={post} />
            ))}

            {feed.data && (
              <Pagination
                page={feed.data.page}
                pageSize={feed.data.pageSize}
                total={feed.data.total}
                onChange={setPage}
                className="pt-4"
              />
            )}
          </div>
        )}
      </div>

      {/* 右侧辅助栏 */}
      <aside className="space-y-4">
        {/* 快捷操作 */}
        <div className="rounded-xl border border-slate-200 bg-white p-4 dark:border-slate-800 dark:bg-slate-900">
          <div className="flex flex-col gap-2">
            <Link
              to="/posts/new"
              className="inline-flex items-center justify-center gap-2 rounded-lg bg-brand-600 px-4 py-2 text-sm font-medium text-white transition hover:bg-brand-700"
            >
              <PenSquare className="h-4 w-4" />
              发布帖子
            </Link>
            <Link
              to="/questions/new"
              className="inline-flex items-center justify-center gap-2 rounded-lg border border-slate-300 px-4 py-2 text-sm font-medium text-slate-700 transition hover:bg-slate-50 dark:border-slate-600 dark:text-slate-200 dark:hover:bg-slate-800"
            >
              <HelpCircle className="h-4 w-4" />
              发起提问
            </Link>
          </div>
        </div>

        {/* 板块列表 */}
        <div className="rounded-xl border border-slate-200 bg-white p-4 dark:border-slate-800 dark:bg-slate-900">
          <h2 className="mb-3 text-sm font-semibold text-slate-900 dark:text-slate-100">
            板块
          </h2>
          {boards.isLoading ? (
            <p className="text-sm text-slate-400">加载中…</p>
          ) : (
            <ul className="space-y-1">
              {(boards.data ?? [])
                .filter((board) => board.active)
                .map((board) => (
                  <li key={board.id}>
                    <Link
                      to={`/boards/${board.slug}`}
                      className="flex items-center justify-between rounded-lg px-2 py-1.5 text-sm text-slate-700 transition hover:bg-slate-50 dark:text-slate-300 dark:hover:bg-slate-800"
                    >
                      <span className="truncate">{board.name}</span>
                      <span className="shrink-0 text-xs text-slate-400">
                        {board.postCount}
                      </span>
                    </Link>
                  </li>
                ))}
            </ul>
          )}
        </div>

        {/* 热门标签 */}
        <div className="rounded-xl border border-slate-200 bg-white p-4 dark:border-slate-800 dark:bg-slate-900">
          <h2 className="mb-3 flex items-center gap-1.5 text-sm font-semibold text-slate-900 dark:text-slate-100">
            <TagIcon className="h-4 w-4" />
            热门标签
          </h2>
          <div className="flex flex-wrap gap-1.5">
            {(tags.data ?? [])
              .filter((tag) => tag.active)
              .slice(0, 20)
              .map((tag) => (
                <TagBadge key={tag.id} id={tag.id} name={tag.name} />
              ))}
          </div>
          <Link
            to="/tags"
            className="mt-3 block text-xs text-brand-600 hover:underline dark:text-brand-400"
          >
            查看全部标签 →
          </Link>
        </div>

        {/* 最新公告 */}
        <div className="rounded-xl border border-slate-200 bg-white p-4 dark:border-slate-800 dark:bg-slate-900">
          <h2 className="mb-3 text-sm font-semibold text-slate-900 dark:text-slate-100">
            最新公告
          </h2>
          <ul className="space-y-2">
            {(announcements.data ?? []).map((item) => (
              <li key={item.id}>
                <Link
                  to={`/announcements/${item.id}`}
                  className="block text-sm text-slate-700 hover:text-brand-600 dark:text-slate-300 dark:hover:text-brand-400"
                >
                  <span className="line-clamp-1">{item.title}</span>
                  <time
                    dateTime={item.publishedAt}
                    className="text-xs text-slate-400"
                  >
                    {formatDate(item.publishedAt)}
                  </time>
                </Link>
              </li>
            ))}
          </ul>
        </div>
      </aside>
    </div>
  );
}
