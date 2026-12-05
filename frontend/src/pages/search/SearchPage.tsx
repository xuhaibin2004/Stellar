import { useSearchParams } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { Link } from 'react-router-dom';
import { Search as SearchIcon } from 'lucide-react';
import { searchByType, searchOverview } from '@/api/search';
import { listBoards, listTags } from '@/api/board';
import { HighlightText } from '@/components/common/HighlightText';
import { ListSkeleton } from '@/components/common/LoadingSkeleton';
import { EmptyState } from '@/components/common/EmptyState';
import { Pagination } from '@/components/content/Pagination';
import type { SearchItem, SearchTab, SearchType } from '@/types/search';
import { formatDate } from '@/utils/format';
import { cn } from '@/utils/cn';

const TABS: { value: SearchTab; label: string }[] = [
  { value: 'all', label: '综合' },
  { value: 'post', label: '帖子' },
  { value: 'question', label: '问题' },
  { value: 'answer', label: '回答' },
  { value: 'user', label: '用户' },
  { value: 'tag', label: '标签' },
];

const SORTS: { value: string; label: string }[] = [
  { value: 'relevance', label: '相关度' },
  { value: 'latest', label: '最新' },
  { value: 'hot', label: '热门' },
  { value: 'likes', label: '最多赞' },
];

/** 结果条目跳转路径。 */
function itemPath(item: SearchItem): string {
  switch (item.type) {
    case 'post':
      return `/posts/${item.id}`;
    case 'question':
      return `/questions/${item.id}`;
    case 'answer':
      return item.questionId ? `/questions/${item.questionId}` : '#';
    case 'user':
      return `/users/${item.id}`;
    case 'tag':
      return `/tags/${item.id}`;
    default:
      return '#';
  }
}

/** 单条搜索结果。 */
function SearchResultItem({ item }: { item: SearchItem }) {
  return (
    <article className="rounded-xl border border-slate-200 bg-white p-4 transition hover:border-slate-300 dark:border-slate-800 dark:bg-slate-900 dark:hover:border-slate-700">
      <div className="mb-1.5 flex flex-wrap items-center gap-2 text-xs">
        <span className="rounded bg-slate-100 px-1.5 py-0.5 font-medium text-slate-500 dark:bg-slate-800 dark:text-slate-400">
          {TABS.find((t) => t.value === item.type)?.label ?? item.type}
        </span>
        {item.matchedByTag && (
          <span className="rounded bg-brand-50 px-1.5 py-0.5 font-medium text-brand-700 dark:bg-brand-950/60 dark:text-brand-300">
            标签匹配
          </span>
        )}
        {item.solved && (
          <span className="rounded bg-emerald-50 px-1.5 py-0.5 font-medium text-emerald-700 dark:bg-emerald-950/50 dark:text-emerald-300">
            已解决
          </span>
        )}
        {item.board && (
          <Link
            to={`/boards/${item.board.slug}`}
            className="text-slate-400 hover:text-brand-600"
          >
            {item.board.name}
          </Link>
        )}
        <time dateTime={item.createdAt} className="ml-auto text-slate-400">
          {formatDate(item.createdAt)}
        </time>
      </div>

      <h3 className="text-base font-semibold leading-snug">
        <Link
          to={itemPath(item)}
          className="text-slate-900 hover:text-brand-600 dark:text-slate-100 dark:hover:text-brand-400"
        >
          {/* 标题高亮：纯 React 节点切片渲染，禁止 dangerouslySetInnerHTML */}
          <HighlightText text={item.title} highlights={item.titleHighlights} />
        </Link>
      </h3>

      {item.snippet && (
        <p className="mt-1.5 line-clamp-2 text-sm text-slate-600 dark:text-slate-400">
          <HighlightText text={item.snippet} highlights={item.snippetHighlights} />
        </p>
      )}

      {item.bio && (
        <p className="mt-1.5 line-clamp-2 text-sm text-slate-600 dark:text-slate-400">
          {item.bio}
        </p>
      )}

      <div className="mt-2 flex flex-wrap items-center gap-3 text-xs text-slate-500 dark:text-slate-400">
        {item.author && <span>{item.author.nickname}</span>}
        {item.tags.length > 0 && (
          <span className="flex flex-wrap gap-1">
            {item.tags.map((tag) => (
              <Link
                key={tag.id}
                to={`/tags/${tag.id}`}
                className="rounded-full bg-slate-100 px-2 py-0.5 hover:bg-brand-50 hover:text-brand-700 dark:bg-slate-800"
              >
                {tag.name}
              </Link>
            ))}
          </span>
        )}
        {item.answerCount !== null && <span>{item.answerCount} 回答</span>}
      </div>
    </article>
  );
}

/** 搜索结果页：/search?q=&type=&sort=&boardId=&tagId=&authorId=&from=&to=&solved=&page= */
export function SearchPage() {
  const [searchParams, setSearchParams] = useSearchParams();

  const q = searchParams.get('q') ?? '';
  const type = (searchParams.get('type') ?? 'all') as SearchTab;
  const sort = searchParams.get('sort') ?? 'relevance';
  const boardId = searchParams.get('boardId') ?? undefined;
  const tagId = searchParams.get('tagId') ?? undefined;
  const authorId = searchParams.get('authorId') ?? undefined;
  const from = searchParams.get('from') ?? undefined;
  const to = searchParams.get('to') ?? undefined;
  const solvedParam = searchParams.get('solved');
  const solved =
    solvedParam === 'true' ? true : solvedParam === 'false' ? false : undefined;
  const page = Number(searchParams.get('page') ?? '1') || 1;

  /** 更新 URL 参数（全部条件同步到 URL，可分享 / 可回退）。 */
  const updateParam = (patch: Record<string, string | null>) => {
    const next = new URLSearchParams(searchParams);
    for (const [key, value] of Object.entries(patch)) {
      if (value === null || value === '') next.delete(key);
      else next.set(key, value);
    }
    // 除翻页外，任何条件变化都回到第 1 页
    if (!('page' in patch)) next.delete('page');
    setSearchParams(next);
  };

  const overview = useQuery({
    queryKey: ['search-overview', q, boardId, tagId, authorId, from, to, solved],
    queryFn: () =>
      searchOverview({ q, limit: 5, boardId, tagId, authorId, from, to, solved }),
    enabled: Boolean(q) && type === 'all',
  });

  const typed = useQuery({
    queryKey: [
      'search-typed',
      q,
      type,
      sort,
      boardId,
      tagId,
      authorId,
      from,
      to,
      solved,
      page,
    ],
    queryFn: () =>
      searchByType(type as SearchType, {
        q,
        page,
        pageSize: 10,
        sort: sort as 'relevance' | 'latest' | 'hot' | 'likes',
        boardId,
        tagId,
        authorId,
        from,
        to,
        solved,
      }),
    enabled: Boolean(q) && type !== 'all',
  });

  const boards = useQuery({
    queryKey: ['boards'],
    queryFn: listBoards,
    enabled: type === 'all' || type === 'post' || type === 'question',
  });

  const tags = useQuery({
    queryKey: ['tags-all'],
    queryFn: () => listTags(50),
    enabled: type === 'all' || type === 'post' || type === 'question',
  });

  // Tab 角标：优先用当前查询返回的 counts
  const counts =
    type === 'all' ? overview.data?.counts : typed.data?.counts;

  const loading = type === 'all' ? overview.isLoading : typed.isLoading;

  if (!q) {
    return (
      <EmptyState
        icon={<SearchIcon className="h-8 w-8" />}
        title="请输入搜索关键词"
        description="在顶栏搜索框输入关键词开始搜索"
      />
    );
  }

  return (
    <div className="grid gap-6 lg:grid-cols-[1fr_260px]">
      <div className="min-w-0">
        <h1 className="mb-1 text-lg font-semibold text-slate-900 dark:text-slate-100">
          「{q}」的搜索结果
        </h1>

        {/* Tab 切换（带命中数角标） */}
        <div className="mb-4 flex items-center gap-1 overflow-x-auto rounded-xl border border-slate-200 bg-white p-1 dark:border-slate-800 dark:bg-slate-900">
          {TABS.map((tab) => {
            const count = counts?.[tab.value];
            return (
              <button
                key={tab.value}
                type="button"
                onClick={() => updateParam({ type: tab.value })}
                className={cn(
                  'inline-flex shrink-0 items-center gap-1.5 rounded-lg px-3 py-1.5 text-sm font-medium transition',
                  type === tab.value
                    ? 'bg-brand-600 text-white'
                    : 'text-slate-600 hover:bg-slate-100 dark:text-slate-300 dark:hover:bg-slate-800',
                )}
              >
                {tab.label}
                {typeof count === 'number' && (
                  <span
                    className={cn(
                      'rounded-full px-1.5 text-xs',
                      type === tab.value
                        ? 'bg-white/20 text-white'
                        : 'bg-slate-100 text-slate-500 dark:bg-slate-800 dark:text-slate-400',
                    )}
                  >
                    {count}
                  </span>
                )}
              </button>
            );
          })}
        </div>

        {/* 排序（分类型 Tab 才有） */}
        {type !== 'all' && (
          <div className="mb-4 flex items-center gap-2 text-sm">
            <span className="text-slate-500">排序：</span>
            {SORTS.filter(
              (s) => s.value !== 'likes' || type === 'post' || type === 'answer',
            ).map((option) => (
              <button
                key={option.value}
                type="button"
                onClick={() => updateParam({ sort: option.value })}
                className={cn(
                  'rounded-lg px-2.5 py-1 transition',
                  sort === option.value
                    ? 'bg-slate-100 font-medium text-slate-900 dark:bg-slate-800 dark:text-slate-100'
                    : 'text-slate-500 hover:text-slate-800 dark:text-slate-400',
                )}
              >
                {option.label}
              </button>
            ))}
          </div>
        )}

        {/* 结果 */}
        {loading ? (
          <ListSkeleton rows={4} />
        ) : type === 'all' ? (
          !overview.data || overview.data.groups.length === 0 ? (
            <EmptyState title="没有找到相关内容" description="换个关键词试试" />
          ) : (
            <div className="space-y-6">
              {overview.data.groups.map((group) => (
                <section key={group.type}>
                  <div className="mb-2 flex items-center justify-between">
                    <h2 className="text-sm font-semibold text-slate-700 dark:text-slate-200">
                      {TABS.find((t) => t.value === group.type)?.label ?? group.type}
                      <span className="ml-1.5 text-xs font-normal text-slate-400">
                        共 {group.total} 条
                      </span>
                    </h2>
                    {group.total > group.items.length && (
                      <button
                        type="button"
                        onClick={() => updateParam({ type: group.type })}
                        className="text-xs text-brand-600 hover:underline dark:text-brand-400"
                      >
                        查看全部 →
                      </button>
                    )}
                  </div>
                  {group.items.length === 0 ? (
                    <p className="rounded-lg border border-dashed border-slate-200 px-4 py-4 text-center text-sm text-slate-400 dark:border-slate-700">
                      暂无结果
                    </p>
                  ) : (
                    <div className="space-y-2.5">
                      {group.items.map((item) => (
                        <SearchResultItem key={`${item.type}-${item.id}`} item={item} />
                      ))}
                    </div>
                  )}
                </section>
              ))}
            </div>
          )
        ) : !typed.data || typed.data.page.list.length === 0 ? (
          <EmptyState title="没有找到相关内容" description="换个关键词或调整筛选条件" />
        ) : (
          <div className="space-y-3">
            {typed.data.page.list.map((item) => (
              <SearchResultItem key={`${item.type}-${item.id}`} item={item} />
            ))}
            <Pagination
              page={typed.data.page.page}
              pageSize={typed.data.page.pageSize}
              total={typed.data.page.total}
              onChange={(next) => updateParam({ page: String(next) })}
              className="pt-4"
            />
          </div>
        )}
      </div>

      {/* 侧边筛选 */}
      <aside className="space-y-4">
        {(type === 'all' || type === 'post' || type === 'question') && (
          <>
            <div className="rounded-xl border border-slate-200 bg-white p-4 dark:border-slate-800 dark:bg-slate-900">
              <h2 className="mb-2.5 text-sm font-semibold text-slate-900 dark:text-slate-100">
                板块
              </h2>
              <select
                value={boardId ?? ''}
                onChange={(event) =>
                  updateParam({ boardId: event.target.value || null })
                }
                className="w-full rounded-lg border border-slate-300 px-2.5 py-1.5 text-sm outline-none dark:border-slate-700 dark:bg-slate-800"
              >
                <option value="">全部板块</option>
                {(boards.data ?? [])
                  .filter((b) => b.active)
                  .map((board) => (
                    <option key={board.id} value={board.id}>
                      {board.name}
                    </option>
                  ))}
              </select>
            </div>

            <div className="rounded-xl border border-slate-200 bg-white p-4 dark:border-slate-800 dark:bg-slate-900">
              <h2 className="mb-2.5 text-sm font-semibold text-slate-900 dark:text-slate-100">
                标签
              </h2>
              <select
                value={tagId ?? ''}
                onChange={(event) =>
                  updateParam({ tagId: event.target.value || null })
                }
                className="w-full rounded-lg border border-slate-300 px-2.5 py-1.5 text-sm outline-none dark:border-slate-700 dark:bg-slate-800"
              >
                <option value="">全部标签</option>
                {(tags.data ?? [])
                  .filter((t) => t.active)
                  .map((tag) => (
                    <option key={tag.id} value={tag.id}>
                      {tag.name}
                    </option>
                  ))}
              </select>
            </div>

            <div className="rounded-xl border border-slate-200 bg-white p-4 dark:border-slate-800 dark:bg-slate-900">
              <h2 className="mb-2.5 text-sm font-semibold text-slate-900 dark:text-slate-100">
                发布时间
              </h2>
              <div className="space-y-2">
                <input
                  type="date"
                  value={from ?? ''}
                  onChange={(event) =>
                    updateParam({ from: event.target.value || null })
                  }
                  aria-label="起始日期"
                  className="w-full rounded-lg border border-slate-300 px-2.5 py-1.5 text-sm outline-none dark:border-slate-700 dark:bg-slate-800"
                />
                <input
                  type="date"
                  value={to ?? ''}
                  onChange={(event) =>
                    updateParam({ to: event.target.value || null })
                  }
                  aria-label="截止日期"
                  className="w-full rounded-lg border border-slate-300 px-2.5 py-1.5 text-sm outline-none dark:border-slate-700 dark:bg-slate-800"
                />
              </div>
            </div>
          </>
        )}

        {(type === 'question' || type === 'answer' || type === 'all') && (
          <div className="rounded-xl border border-slate-200 bg-white p-4 dark:border-slate-800 dark:bg-slate-900">
            <h2 className="mb-2.5 text-sm font-semibold text-slate-900 dark:text-slate-100">
              解决状态
            </h2>
            <select
              value={solvedParam ?? ''}
              onChange={(event) =>
                updateParam({ solved: event.target.value || null })
              }
              className="w-full rounded-lg border border-slate-300 px-2.5 py-1.5 text-sm outline-none dark:border-slate-700 dark:bg-slate-800"
            >
              <option value="">全部</option>
              <option value="true">已解决</option>
              <option value="false">未解决</option>
            </select>
          </div>
        )}
      </aside>
    </div>
  );
}
