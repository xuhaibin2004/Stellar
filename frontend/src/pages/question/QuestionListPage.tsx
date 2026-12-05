import { useState } from 'react';
import { Link } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { HelpCircle, PenSquare } from 'lucide-react';
import { listQuestions } from '@/api/question';
import { QuestionCard } from '@/components/content/QuestionCard';
import { ListSkeleton } from '@/components/common/LoadingSkeleton';
import { EmptyState } from '@/components/common/EmptyState';
import { Pagination } from '@/components/content/Pagination';
import { useAuthStore } from '@/stores/authStore';
import { cn } from '@/utils/cn';

type SortType = 'latest' | 'hot';
type FilterType = 'all' | 'unsolved' | 'solved' | 'unanswered';

const FILTERS: { value: FilterType; label: string }[] = [
  { value: 'all', label: '全部' },
  { value: 'unsolved', label: '未解决' },
  { value: 'solved', label: '已解决' },
  { value: 'unanswered', label: '零回答' },
];

/** 问答广场：/questions */
export function QuestionListPage() {
  const isLoggedIn = Boolean(useAuthStore((state) => state.accessToken));
  const [sort, setSort] = useState<SortType>('latest');
  const [filter, setFilter] = useState<FilterType>('all');
  const [page, setPage] = useState(1);

  const { data, isLoading, isError, error } = useQuery({
    queryKey: ['questions', sort, filter, page],
    queryFn: () =>
      listQuestions({
        sort,
        page,
        pageSize: 10,
        ...(filter === 'solved' ? { solved: true } : {}),
        ...(filter === 'unsolved' ? { solved: false } : {}),
        ...(filter === 'unanswered' ? { answered: false } : {}),
      }),
    staleTime: 30_000,
  });

  return (
    <div>
      <div className="mb-4 flex flex-wrap items-center justify-between gap-3">
        <h1 className="text-xl font-semibold text-slate-900 dark:text-slate-100">
          问答广场
        </h1>
        {isLoggedIn && (
          <Link
            to="/questions/new"
            className="inline-flex items-center gap-1.5 rounded-lg bg-brand-600 px-4 py-2 text-sm font-medium text-white transition hover:bg-brand-700"
          >
            <PenSquare className="h-4 w-4" />
            发起提问
          </Link>
        )}
      </div>

      {/* 筛选栏 */}
      <div className="mb-4 flex flex-wrap items-center gap-2 rounded-xl border border-slate-200 bg-white p-2 dark:border-slate-800 dark:bg-slate-900">
        <div className="flex items-center gap-1">
          {FILTERS.map((item) => (
            <button
              key={item.value}
              type="button"
              onClick={() => {
                setFilter(item.value);
                setPage(1);
              }}
              className={cn(
                'rounded-lg px-3 py-1.5 text-sm font-medium transition',
                filter === item.value
                  ? 'bg-brand-600 text-white'
                  : 'text-slate-600 hover:bg-slate-100 dark:text-slate-300 dark:hover:bg-slate-800',
              )}
            >
              {item.label}
            </button>
          ))}
        </div>

        <div className="ml-auto flex items-center gap-1">
          {(['latest', 'hot'] as SortType[]).map((value) => (
            <button
              key={value}
              type="button"
              onClick={() => {
                setSort(value);
                setPage(1);
              }}
              className={cn(
                'rounded-lg px-3 py-1.5 text-sm font-medium transition',
                sort === value
                  ? 'bg-slate-100 text-slate-900 dark:bg-slate-800 dark:text-slate-100'
                  : 'text-slate-500 hover:text-slate-800 dark:text-slate-400',
              )}
            >
              {value === 'latest' ? '最新' : '热门'}
            </button>
          ))}
        </div>
      </div>

      {isLoading ? (
        <ListSkeleton rows={4} />
      ) : isError ? (
        <p className="text-sm text-rose-600 dark:text-rose-400">
          {error instanceof Error ? error.message : '加载失败'}
        </p>
      ) : !data || data.list.length === 0 ? (
        <EmptyState
          icon={<HelpCircle className="h-8 w-8" />}
          title="还没有问题"
          description="遇到技术难题？来提问吧"
          action={{ label: '发起第一个提问', to: '/questions/new' }}
        />
      ) : (
        <div className="space-y-3">
          {data.list.map((question) => (
            <QuestionCard key={question.id} question={question} />
          ))}
          <Pagination
            page={data.page}
            pageSize={data.pageSize}
            total={data.total}
            onChange={setPage}
            className="pt-4"
          />
        </div>
      )}
    </div>
  );
}
