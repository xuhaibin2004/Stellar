import { useState } from 'react';
import { useParams } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Plus, Users } from 'lucide-react';
import { followTag, getTag, unfollowTag } from '@/api/board';
import { listPosts } from '@/api/post';
import { listQuestions } from '@/api/question';
import { PostCard } from '@/components/content/PostCard';
import { QuestionCard } from '@/components/content/QuestionCard';
import { ListSkeleton, ErrorState } from '@/components/common/LoadingSkeleton';
import { EmptyState } from '@/components/common/EmptyState';
import { Pagination } from '@/components/content/Pagination';
import { useAuthStore } from '@/stores/authStore';
import { cn } from '@/utils/cn';
import { toast } from 'sonner';

type Tab = 'posts' | 'questions';

/** 标签详情页：/tags/:id */
export function TagDetailPage() {
  const { id = '' } = useParams();
  const queryClient = useQueryClient();
  const isLoggedIn = Boolean(useAuthStore((state) => state.accessToken));
  const [tab, setTab] = useState<Tab>('posts');
  const [page, setPage] = useState(1);

  const tag = useQuery({
    queryKey: ['tag', id],
    queryFn: () => getTag(id),
    enabled: Boolean(id),
  });

  const posts = useQuery({
    queryKey: ['tag-posts', id, page],
    queryFn: () => listPosts({ tagId: id, page, pageSize: 10 }),
    enabled: tab === 'posts' && Boolean(id),
  });

  const questions = useQuery({
    queryKey: ['tag-questions', id, page],
    queryFn: () => listQuestions({ tagId: id, page, pageSize: 10 }),
    enabled: tab === 'questions' && Boolean(id),
  });

  const toggleFollow = useMutation({
    mutationFn: () => {
      const following = tag.data?.following ?? false;
      return following ? unfollowTag(id) : followTag(id);
    },
    onSuccess: (result) => {
      toast.success(result.following ? '已关注标签' : '已取消关注');
      void queryClient.invalidateQueries({ queryKey: ['tag', id] });
      void queryClient.invalidateQueries({ queryKey: ['tags-following'] });
    },
    onError: (error: Error) => toast.error(error.message || '操作失败'),
  });

  if (tag.isLoading) return <ListSkeleton rows={3} />;
  if (tag.isError || !tag.data) {
    return (
      <ErrorState
        message={tag.error instanceof Error ? tag.error.message : '标签不存在'}
        onRetry={() => void tag.refetch()}
      />
    );
  }

  const active = tab === 'posts' ? posts : questions;
  const following = tag.data.following ?? false;

  return (
    <div>
      {/* 头部 */}
      <div className="mb-4 rounded-xl border border-slate-200 bg-white p-5 dark:border-slate-800 dark:bg-slate-900">
        <div className="flex flex-wrap items-start justify-between gap-3">
          <div>
            <h1 className="text-xl font-semibold text-slate-900 dark:text-slate-100">
              {tag.data.name}
            </h1>
            {tag.data.description && (
              <p className="mt-1.5 text-sm text-slate-600 dark:text-slate-400">
                {tag.data.description}
              </p>
            )}
            <div className="mt-3 flex gap-4 text-xs text-slate-500 dark:text-slate-400">
              <span>{tag.data.postCount} 篇帖子</span>
              <span>{tag.data.questionCount} 个问题</span>
              <span className="inline-flex items-center gap-1">
                <Users className="h-3.5 w-3.5" />
                {tag.data.followerCount} 人关注
              </span>
            </div>
          </div>

          {isLoggedIn && (
            <button
              type="button"
              onClick={() => toggleFollow.mutate()}
              disabled={toggleFollow.isPending}
              className={cn(
                'inline-flex items-center gap-1.5 rounded-lg px-4 py-2 text-sm font-medium transition disabled:opacity-50',
                following
                  ? 'border border-slate-300 text-slate-700 hover:bg-slate-50 dark:border-slate-600 dark:text-slate-200 dark:hover:bg-slate-800'
                  : 'bg-brand-600 text-white hover:bg-brand-700',
              )}
            >
              {!following && <Plus className="h-4 w-4" />}
              {following ? '已关注' : '关注标签'}
            </button>
          )}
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
      ) : !active.data || active.data.list.length === 0 ? (
        <EmptyState
          title={tab === 'posts' ? '该标签下还没有帖子' : '该标签下还没有问题'}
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
