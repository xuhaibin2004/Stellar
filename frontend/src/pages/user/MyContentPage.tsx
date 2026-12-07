import { useState } from 'react';
import { Link } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Bookmark, FileText, HelpCircle, Scale, Send, Star, Trash2 } from 'lucide-react';
import { deletePost, listMyPosts, publishPost, unfavoritePost } from '@/api/post';
import { deleteQuestion, listMyQuestions } from '@/api/question';
import { listMyFavorites } from '@/api/user';
import { PostCard } from '@/components/content/PostCard';
import { QuestionCard } from '@/components/content/QuestionCard';
import { ConfirmDialog } from '@/components/common/ConfirmDialog';
import {
  CreateAppealModal,
  type CreateAppealInitialValues,
} from '@/components/appeal/CreateAppealModal';
import { ListSkeleton } from '@/components/common/LoadingSkeleton';
import { EmptyState } from '@/components/common/EmptyState';
import { Pagination } from '@/components/content/Pagination';
import type { MyPostStatus, MyQuestionStatus } from '@/types/content';
import { cn } from '@/utils/cn';
import { toast } from 'sonner';

type Tab = 'posts' | 'questions' | 'favorites';

const POST_STATUS: { value: MyPostStatus; label: string }[] = [
  { value: 'ALL', label: '全部' },
  { value: 'DRAFT', label: '草稿' },
  { value: 'PENDING', label: '待审核' },
  { value: 'REJECTED', label: '未通过' },
  { value: 'PUBLISHED', label: '已发布' },
];

const QUESTION_STATUS: { value: MyQuestionStatus; label: string }[] = [
  { value: 'ALL', label: '全部' },
  { value: 'PUBLISHED', label: '已发布' },
  { value: 'PENDING', label: '待审核' },
  { value: 'REJECTED', label: '未通过' },
];

/** 我的创作与收藏：/me/content（需登录）。 */
export function MyContentPage() {
  const queryClient = useQueryClient();
  const [tab, setTab] = useState<Tab>('posts');
  const [postStatus, setPostStatus] = useState<MyPostStatus>('ALL');
  const [questionStatus, setQuestionStatus] = useState<MyQuestionStatus>('ALL');
  const [page, setPage] = useState(1);
  const [pendingDelete, setPendingDelete] = useState<{
    kind: 'post' | 'question';
    id: string;
  } | null>(null);
  const [appealTarget, setAppealTarget] =
    useState<CreateAppealInitialValues | null>(null);

  const posts = useQuery({
    queryKey: ['my-posts', postStatus, page],
    queryFn: () => listMyPosts(postStatus, page, 10),
    enabled: tab === 'posts',
  });

  const questions = useQuery({
    queryKey: ['my-questions', questionStatus, page],
    queryFn: () => listMyQuestions(questionStatus, page, 10),
    enabled: tab === 'questions',
  });

  const favorites = useQuery({
    queryKey: ['my-favorites', page],
    queryFn: () => listMyFavorites(page, 10),
    enabled: tab === 'favorites',
  });

  const publish = useMutation({
    mutationFn: (id: string) => publishPost(id),
    onSuccess: () => {
      toast.success('已提交发布');
      void queryClient.invalidateQueries({ queryKey: ['my-posts'] });
    },
    onError: (error: Error) => toast.error(error.message || '发布失败'),
  });

  const remove = useMutation({
    mutationFn: () => {
      if (!pendingDelete) throw new Error('无待删除项');
      return pendingDelete.kind === 'post'
        ? deletePost(pendingDelete.id)
        : deleteQuestion(pendingDelete.id);
    },
    onSuccess: () => {
      toast.success('已删除');
      setPendingDelete(null);
      void queryClient.invalidateQueries({ queryKey: ['my-posts'] });
      void queryClient.invalidateQueries({ queryKey: ['my-questions'] });
    },
    onError: (error: Error) => toast.error(error.message || '删除失败'),
  });

  const unfavorite = useMutation({
    mutationFn: (id: string) => unfavoritePost(id),
    onSuccess: () => {
      toast.success('已取消收藏');
      void queryClient.invalidateQueries({ queryKey: ['my-favorites'] });
    },
    onError: (error: Error) => toast.error(error.message || '操作失败'),
  });

  const active = tab === 'posts' ? posts : tab === 'questions' ? questions : favorites;

  return (
    <div>
      <h1 className="mb-4 text-xl font-semibold text-slate-900 dark:text-slate-100">
        我的创作
      </h1>

      {/* Tab */}
      <div className="mb-4 flex items-center gap-1 overflow-x-auto rounded-xl border border-slate-200 bg-white p-1 dark:border-slate-800 dark:bg-slate-900">
        {(
          [
            { value: 'posts', label: '我的帖子', icon: FileText },
            { value: 'questions', label: '我的提问', icon: HelpCircle },
            { value: 'favorites', label: '我的收藏', icon: Bookmark },
          ] as const
        ).map((item) => {
          const Icon = item.icon;
          return (
            <button
              key={item.value}
              type="button"
              onClick={() => {
                setTab(item.value);
                setPage(1);
              }}
              className={cn(
                'inline-flex shrink-0 items-center gap-1.5 rounded-lg px-4 py-1.5 text-sm font-medium transition',
                tab === item.value
                  ? 'bg-brand-600 text-white'
                  : 'text-slate-600 hover:bg-slate-100 dark:text-slate-300 dark:hover:bg-slate-800',
              )}
            >
              <Icon className="h-4 w-4" />
              {item.label}
            </button>
          );
        })}
      </div>

      {/* 状态筛选 */}
      {tab === 'posts' && (
        <div className="mb-4 flex flex-wrap gap-1.5">
          {POST_STATUS.map((item) => (
            <button
              key={item.value}
              type="button"
              onClick={() => {
                setPostStatus(item.value);
                setPage(1);
              }}
              className={cn(
                'rounded-lg px-3 py-1 text-sm transition',
                postStatus === item.value
                  ? 'bg-slate-200 font-medium text-slate-900 dark:bg-slate-700 dark:text-slate-100'
                  : 'text-slate-500 hover:bg-slate-100 dark:text-slate-400 dark:hover:bg-slate-800',
              )}
            >
              {item.label}
            </button>
          ))}
        </div>
      )}

      {tab === 'questions' && (
        <div className="mb-4 flex flex-wrap gap-1.5">
          {QUESTION_STATUS.map((item) => (
            <button
              key={item.value}
              type="button"
              onClick={() => {
                setQuestionStatus(item.value);
                setPage(1);
              }}
              className={cn(
                'rounded-lg px-3 py-1 text-sm transition',
                questionStatus === item.value
                  ? 'bg-slate-200 font-medium text-slate-900 dark:bg-slate-700 dark:text-slate-100'
                  : 'text-slate-500 hover:bg-slate-100 dark:text-slate-400 dark:hover:bg-slate-800',
              )}
            >
              {item.label}
            </button>
          ))}
        </div>
      )}

      {/* 列表 */}
      {active.isLoading ? (
        <ListSkeleton rows={4} />
      ) : !active.data || active.data.list.length === 0 ? (
        <EmptyState
          title={
            tab === 'posts'
              ? '还没有帖子'
              : tab === 'questions'
                ? '还没有提问'
                : '还没有收藏'
          }
          action={
            tab === 'posts'
              ? { label: '发布第一篇帖子', to: '/posts/new' }
              : tab === 'questions'
                ? { label: '发起第一个提问', to: '/questions/new' }
                : { label: '去逛逛', to: '/' }
          }
        />
      ) : tab === 'posts' ? (
        <div className="space-y-3">
          {(posts.data?.list ?? []).map((post) => (
            <div key={post.id}>
              <PostCard post={post} showStatus />
              <div className="mt-2 flex items-center gap-2">
                <Link
                  to={`/posts/${post.id}/edit`}
                  className="rounded-lg border border-slate-200 px-3 py-1 text-sm text-slate-600 hover:bg-slate-50 dark:border-slate-700 dark:text-slate-300 dark:hover:bg-slate-800"
                >
                  {post.status === 'REJECTED' ? '修改后重新发布' : '编辑'}
                </Link>
                {post.status === 'REJECTED' && (
                  <button
                    type="button"
                    onClick={() =>
                      setAppealTarget({
                        appealType: 'CONTENT_REJECT',
                        targetType: 'POST',
                        targetId: post.id,
                      })
                    }
                    className="inline-flex items-center gap-1 rounded-lg border border-rose-200 bg-rose-50 px-3 py-1 text-sm font-medium text-rose-700 hover:bg-rose-100 dark:border-rose-900/50 dark:bg-rose-950/30 dark:text-rose-300"
                  >
                    <Scale className="h-3.5 w-3.5" />
                    去申诉
                  </button>
                )}
                {post.status === 'DRAFT' && (
                  <button
                    type="button"
                    onClick={() => publish.mutate(post.id)}
                    disabled={publish.isPending}
                    className="inline-flex items-center gap-1 rounded-lg bg-brand-600 px-3 py-1 text-sm font-medium text-white hover:bg-brand-700 disabled:opacity-50"
                  >
                    <Send className="h-3.5 w-3.5" />
                    发布
                  </button>
                )}
                <button
                  type="button"
                  onClick={() => setPendingDelete({ kind: 'post', id: post.id })}
                  className="ml-auto inline-flex items-center gap-1 rounded-lg border border-slate-200 px-3 py-1 text-sm text-rose-600 hover:bg-rose-50 dark:border-slate-700 dark:hover:bg-rose-950/40"
                >
                  <Trash2 className="h-3.5 w-3.5" />
                  删除
                </button>
              </div>
            </div>
          ))}
          {posts.data && (
            <Pagination
              page={posts.data.page}
              pageSize={posts.data.pageSize}
              total={posts.data.total}
              onChange={setPage}
              className="pt-4"
            />
          )}
        </div>
      ) : tab === 'questions' ? (
        <div className="space-y-3">
          {(questions.data?.list ?? []).map((question) => (
            <div key={question.id}>
              <QuestionCard question={question} showStatus />
              <div className="mt-2 flex items-center gap-2">
                <Link
                  to={`/questions/${question.id}/edit`}
                  className="rounded-lg border border-slate-200 px-3 py-1 text-sm text-slate-600 hover:bg-slate-50 dark:border-slate-700 dark:text-slate-300 dark:hover:bg-slate-800"
                >
                  编辑
                </Link>
                {question.status === 'REJECTED' && (
                  <button
                    type="button"
                    onClick={() =>
                      setAppealTarget({
                        appealType: 'CONTENT_REJECT',
                        targetType: 'QUESTION',
                        targetId: question.id,
                      })
                    }
                    className="inline-flex items-center gap-1 rounded-lg border border-rose-200 bg-rose-50 px-3 py-1 text-sm font-medium text-rose-700 hover:bg-rose-100 dark:border-rose-900/50 dark:bg-rose-950/30 dark:text-rose-300"
                  >
                    <Scale className="h-3.5 w-3.5" />
                    去申诉
                  </button>
                )}
                <button
                  type="button"
                  onClick={() =>
                    setPendingDelete({ kind: 'question', id: question.id })
                  }
                  className="ml-auto inline-flex items-center gap-1 rounded-lg border border-slate-200 px-3 py-1 text-sm text-rose-600 hover:bg-rose-50 dark:border-slate-700 dark:hover:bg-rose-950/40"
                >
                  <Trash2 className="h-3.5 w-3.5" />
                  删除
                </button>
              </div>
            </div>
          ))}
          {questions.data && (
            <Pagination
              page={questions.data.page}
              pageSize={questions.data.pageSize}
              total={questions.data.total}
              onChange={setPage}
              className="pt-4"
            />
          )}
        </div>
      ) : (
        <div className="space-y-3">
          {(favorites.data?.list ?? []).map((post) => (
            <div key={post.id}>
              <PostCard post={post} />
              <div className="mt-2 flex justify-end">
                <button
                  type="button"
                  onClick={() => unfavorite.mutate(post.id)}
                  disabled={unfavorite.isPending}
                  className="inline-flex items-center gap-1 rounded-lg border border-slate-200 px-3 py-1 text-sm text-slate-600 hover:bg-slate-50 disabled:opacity-50 dark:border-slate-700 dark:text-slate-300 dark:hover:bg-slate-800"
                >
                  <Star className="h-3.5 w-3.5" />
                  取消收藏
                </button>
              </div>
            </div>
          ))}
          {favorites.data && (
            <Pagination
              page={favorites.data.page}
              pageSize={favorites.data.pageSize}
              total={favorites.data.total}
              onChange={setPage}
              className="pt-4"
            />
          )}
        </div>
      )}

      <ConfirmDialog
        open={Boolean(pendingDelete)}
        title={pendingDelete?.kind === 'post' ? '删除帖子' : '删除问题'}
        description="删除后不可恢复，确定要删除吗？"
        confirmText="删除"
        danger
        loading={remove.isPending}
        onConfirm={() => remove.mutate()}
        onCancel={() => setPendingDelete(null)}
      />

      <CreateAppealModal
        open={Boolean(appealTarget)}
        initialValues={appealTarget ?? undefined}
        onClose={() => setAppealTarget(null)}
      />
    </div>
  );
}
