import { useState } from 'react';
import { useParams } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { getBoardBySlug } from '@/api/board';
import { listPosts } from '@/api/post';
import { listQuestions } from '@/api/question';
import { PostCard } from '@/components/content/PostCard';
import { QuestionCard } from '@/components/content/QuestionCard';
import { ListSkeleton, ErrorState } from '@/components/common/LoadingSkeleton';
import { EmptyState } from '@/components/common/EmptyState';
import { Pagination } from '@/components/content/Pagination';
import { cn } from '@/utils/cn';

type Tab = 'posts' | 'questions';

/** 板块详情页：/boards/:slug，页内切换「帖子」与「问答」。 */
export function BoardDetailPage() {
  const { slug = '' } = useParams();
  const [tab, setTab] = useState<Tab>('posts');
  const [page, setPage] = useState(1);

  const board = useQuery({
    queryKey: ['board', slug],
    queryFn: () => getBoardBySlug(slug),
    enabled: Boolean(slug),
  });

  const posts = useQuery({
    queryKey: ['board-posts', slug, page],
    queryFn: () => listPosts({ boardId: board.data!.id, page, pageSize: 10 }),
    enabled: tab === 'posts' && Boolean(board.data),
  });

  const questions = useQuery({
    queryKey: ['board-questions', slug, page],
    queryFn: () => listQuestions({ boardId: board.data!.id, page, pageSize: 10 }),
    enabled: tab === 'questions' && Boolean(board.data),
  });

  if (board.isLoading) return <ListSkeleton rows={3} />;
  if (board.isError || !board.data) {
    return (
      <ErrorState
        message={board.error instanceof Error ? board.error.message : '板块不存在'}
        onRetry={() => void board.refetch()}
      />
    );
  }

  const active = tab === 'posts' ? posts : questions;

  return (
    <div>
      {/* 板块头部 */}
      <div className="mb-4 rounded-xl border border-slate-200 bg-white p-5 dark:border-slate-800 dark:bg-slate-900">
        <h1 className="text-xl font-semibold text-slate-900 dark:text-slate-100">
          {board.data.name}
        </h1>
        {board.data.description && (
          <p className="mt-1.5 text-sm text-slate-600 dark:text-slate-400">
            {board.data.description}
          </p>
        )}
        <div className="mt-3 flex gap-4 text-xs text-slate-500 dark:text-slate-400">
          <span>{board.data.postCount} 篇帖子</span>
          <span>{board.data.questionCount} 个问题</span>
        </div>
      </div>

      {/* Tab */}
      <div className="mb-4 flex items-center gap-1 rounded-xl border border-slate-200 bg-white p-1 dark:border-slate-800 dark:bg-slate-900">
        {(
          [
            { value: 'posts', label: '帖子' },
            { value: 'questions', label: '问答' },
          ] as const
        ).map((item) => (
          <button
            key={item.value}
            type="button"
            onClick={() => {
              setTab(item.value);
              setPage(1);
            }}
            className={cn(
              'rounded-lg px-4 py-1.5 text-sm font-medium transition',
              tab === item.value
                ? 'bg-brand-600 text-white'
                : 'text-slate-600 hover:bg-slate-100 dark:text-slate-300 dark:hover:bg-slate-800',
            )}
          >
            {item.label}
          </button>
        ))}
      </div>

      {active.isLoading ? (
        <ListSkeleton rows={4} />
      ) : active.isError ? (
        <ErrorState
          message={active.error instanceof Error ? active.error.message : '加载失败'}
          onRetry={() => void active.refetch()}
        />
      ) : !active.data || active.data.list.length === 0 ? (
        <EmptyState
          title={tab === 'posts' ? '该板块还没有帖子' : '该板块还没有问题'}
          action={
            tab === 'posts'
              ? { label: '发布帖子', to: '/posts/new' }
              : { label: '发起提问', to: '/questions/new' }
          }
        />
      ) : (
        <div className="space-y-3">
          {tab === 'posts'
            ? (posts.data?.list ?? []).map((post) => (
                <PostCard key={post.id} post={post} />
              ))
            : (questions.data?.list ?? []).map((question) => (
                <QuestionCard key={question.id} question={question} />
              ))}
          {active.data && (
            <Pagination
              page={active.data.page}
              pageSize={active.data.pageSize}
              total={active.data.total}
              onChange={setPage}
              className="pt-4"
            />
          )}
        </div>
      )}
    </div>
  );
}
