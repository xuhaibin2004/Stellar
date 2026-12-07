import { useState } from 'react';
import { Link } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Flag, Lock, MessageSquare, Reply, Trash2 } from 'lucide-react';
import { createCommentApi, type CommentApi } from '@/api/comment';
import type { CommentSort, CommentTargetType, CommentView } from '@/types/content';
import { useAuthStore } from '@/stores/authStore';
import { VoteControl } from '@/components/content/VoteControl';
import { Avatar } from '@/components/content/PostCard';
import { ConfirmDialog } from '@/components/common/ConfirmDialog';
import { ReportModal } from '@/components/report/ReportModal';
import { QuickModerationMenu } from '@/components/admin/QuickModerationMenu';
import { EmptyState } from '@/components/common/EmptyState';
import { ListSkeleton } from '@/components/common/LoadingSkeleton';
import { formatRelative } from '@/utils/format';
import { cn } from '@/utils/cn';
import { toast } from 'sonner';

const SORT_OPTIONS: { value: CommentSort; label: string }[] = [
  { value: 'oldest', label: '最早' },
  { value: 'newest', label: '最新' },
  { value: 'score', label: '最热' },
];

/** 评论输入框。 */
function CommentComposer({
  placeholder,
  submitting,
  onSubmit,
  onCancel,
  autoFocus = false,
}: {
  placeholder: string;
  submitting: boolean;
  onSubmit: (content: string) => void;
  onCancel?: () => void;
  autoFocus?: boolean;
}) {
  const [content, setContent] = useState('');

  const handleSubmit = () => {
    const trimmed = content.trim();
    if (!trimmed) return;
    onSubmit(trimmed);
    setContent('');
  };

  return (
    <div className="space-y-2">
      <textarea
        value={content}
        onChange={(event) => setContent(event.target.value)}
        placeholder={placeholder}
        rows={3}
        autoFocus={autoFocus}
        maxLength={1000}
        className="w-full resize-y rounded-lg border border-slate-200 bg-white p-3 text-sm text-slate-900 outline-none transition placeholder:text-slate-400 focus:border-brand-500 dark:border-slate-700 dark:bg-slate-900 dark:text-slate-100"
      />
      <div className="flex items-center justify-end gap-2">
        {onCancel && (
          <button
            type="button"
            onClick={onCancel}
            className="rounded-lg px-3 py-1.5 text-sm text-slate-600 hover:bg-slate-100 dark:text-slate-300 dark:hover:bg-slate-800"
          >
            取消
          </button>
        )}
        <button
          type="button"
          onClick={handleSubmit}
          disabled={submitting || content.trim().length === 0}
          className="rounded-lg bg-brand-600 px-4 py-1.5 text-sm font-medium text-white transition hover:bg-brand-700 disabled:cursor-not-allowed disabled:opacity-50"
        >
          {submitting ? '发送中…' : '发送'}
        </button>
      </div>
    </div>
  );
}

const COMMENT_REPORT_TARGET: Record<
  CommentTargetType,
  'COMMENT' | 'QUESTION_COMMENT' | 'ANSWER_COMMENT'
> = {
  post: 'COMMENT',
  question: 'QUESTION_COMMENT',
  answer: 'ANSWER_COMMENT',
};

/** 单条评论（递归渲染楼中楼）。 */
function CommentItem({
  comment,
  targetType,
  api,
  targetKey,
  locked,
  isReply = false,
  highlightId,
}: {
  comment: CommentView;
  targetType: CommentTargetType;
  api: CommentApi;
  targetKey: readonly unknown[];
  locked: boolean;
  isReply?: boolean;
  highlightId?: string | null;
}) {
  const queryClient = useQueryClient();
  const currentUser = useAuthStore((state) => state.user);
  const isLoggedIn = Boolean(useAuthStore((state) => state.accessToken));
  const [replyOpen, setReplyOpen] = useState(false);
  const [deleteOpen, setDeleteOpen] = useState(false);
  const [reportOpen, setReportOpen] = useState(false);
  const [repliesExpanded, setRepliesExpanded] = useState(false);
  const [extraReplies, setExtraReplies] = useState<CommentView[]>([]);
  const [loadingMore, setLoadingMore] = useState(false);

  const isAuthor = currentUser?.id === comment.author.id;

  const invalidate = () => {
    void queryClient.invalidateQueries({ queryKey: targetKey });
  };

  const createReply = useMutation({
    mutationFn: (content: string) =>
      api.create({ content, parentId: comment.id }),
    onSuccess: () => {
      setReplyOpen(false);
      toast.success('回复已发布');
      invalidate();
    },
    onError: (error: Error) => toast.error(error.message || '回复失败'),
  });

  const remove = useMutation({
    mutationFn: () => api.remove(comment.id),
    onSuccess: () => {
      setDeleteOpen(false);
      toast.success('评论已删除');
      invalidate();
    },
    onError: (error: Error) => toast.error(error.message || '删除失败'),
  });

  const vote = useMutation({
    mutationFn: async (direction: 'UP' | 'DOWN') => {
      // 点击已激活的方向 = 取消投票
      if (direction === 'UP') {
        return comment.myVote === 'UP'
          ? api.unupvote(comment.id)
          : api.upvote(comment.id);
      }
      return comment.myVote === 'DOWN'
        ? api.undownvote(comment.id)
        : api.downvote(comment.id);
    },
    onSuccess: () => invalidate(),
    onError: (error: Error) => toast.error(error.message || '投票失败'),
  });

  /** 展开更多回复：按页加载 /replies。 */
  const loadMoreReplies = async () => {
    setLoadingMore(true);
    try {
      const loaded = extraReplies.length + comment.replies.length;
      const page = Math.floor(loaded / 10) + 1;
      const result = await api.listReplies(comment.id, page, 10);
      setExtraReplies((prev) => {
        const existing = new Set(prev.map((r) => r.id));
        const merged = [...prev];
        for (const item of result.list) {
          if (!existing.has(item.id)) merged.push(item);
        }
        return merged;
      });
      setRepliesExpanded(true);
    } catch (error) {
      toast.error(error instanceof Error ? error.message : '加载回复失败');
    } finally {
      setLoadingMore(false);
    }
  };

  // 主列表自带前几条回复；展开后合并额外加载的
  const visibleReplies = repliesExpanded
    ? [...comment.replies, ...extraReplies]
    : comment.replies;
  const remaining = comment.replyCount - visibleReplies.length;

  return (
    <div
      id={`comment-${comment.id}`}
      className={cn(
        'rounded-lg transition',
        isReply ? 'mt-3' : 'border-b border-slate-100 pb-4 last:border-b-0 dark:border-slate-800',
        highlightId === comment.id &&
          'ring-2 ring-brand-500/60 ring-offset-2 dark:ring-offset-slate-900',
      )}
    >
      <div className="flex gap-2.5">
        <Link to={`/users/${comment.author.id}`} className="shrink-0">
          <Avatar
            nickname={comment.author.nickname}
            avatarUrl={comment.author.avatarUrl}
            size={isReply ? 'sm' : 'md'}
          />
        </Link>

        <div className="min-w-0 flex-1">
          {/* 作者行 */}
          <div className="flex flex-wrap items-center gap-x-2 gap-y-1 text-xs">
            <Link
              to={`/users/${comment.author.id}`}
              className="font-medium text-slate-800 hover:text-brand-600 dark:text-slate-200 dark:hover:text-brand-400"
            >
              {comment.author.nickname}
            </Link>
            {comment.replyToUser && (
              <span className="text-slate-400">
                回复{' '}
                <Link
                  to={`/users/${comment.replyToUser.id}`}
                  className="text-brand-600 hover:underline dark:text-brand-400"
                >
                  @{comment.replyToUser.nickname}
                </Link>
              </span>
            )}
            <time dateTime={comment.createdAt} className="text-slate-400">
              {formatRelative(comment.createdAt)}
            </time>
          </div>

          {/* 内容：纯文本插值渲染，禁止 v-html */}
          <p className="mt-1.5 whitespace-pre-wrap break-words text-sm leading-relaxed text-slate-700 dark:text-slate-200">
            {comment.content}
          </p>

          {/* 操作行 */}
          <div className="mt-2 flex items-center gap-3">
            <VoteControl
              myVote={comment.myVote}
              upvoteCount={comment.upvoteCount}
              downvoteCount={comment.downvoteCount}
              score={comment.score}
              onVote={(direction) => vote.mutate(direction)}
              disabled={!isLoggedIn || vote.isPending}
              size="sm"
            />

            {!locked && isLoggedIn && (
              <button
                type="button"
                onClick={() => setReplyOpen((prev) => !prev)}
                className="inline-flex items-center gap-1 text-xs text-slate-500 hover:text-slate-800 dark:text-slate-400 dark:hover:text-slate-200"
              >
                <Reply className="h-3.5 w-3.5" />
                回复
              </button>
            )}

            {isLoggedIn && !isAuthor && (
              <button
                type="button"
                onClick={() => setReportOpen(true)}
                className="inline-flex items-center gap-1 text-xs text-slate-400 hover:text-rose-600"
              >
                <Flag className="h-3.5 w-3.5" />
                举报
              </button>
            )}

            {isAuthor && (
              <button
                type="button"
                onClick={() => setDeleteOpen(true)}
                className="inline-flex items-center gap-1 text-xs text-slate-400 hover:text-rose-600"
              >
                <Trash2 className="h-3.5 w-3.5" />
                删除
              </button>
            )}

            <QuickModerationMenu
              targetType={COMMENT_REPORT_TARGET[targetType]}
              targetId={comment.id}
              authorRole={comment.author.role}
              compact
              onCompleted={() => invalidate()}
            />
          </div>

          {/* 回复输入框 */}
          {replyOpen && (
            <div className="mt-3">
              <CommentComposer
                placeholder={`回复 @${comment.author.nickname}…`}
                submitting={createReply.isPending}
                autoFocus
                onSubmit={(content) => createReply.mutate(content)}
                onCancel={() => setReplyOpen(false)}
              />
            </div>
          )}

          {/* 楼中楼 */}
          {visibleReplies.length > 0 && (
            <div className="mt-2 border-l-2 border-slate-100 pl-3 dark:border-slate-800">
              {visibleReplies.map((reply) => (
                <CommentItem
                  key={reply.id}
                  comment={reply}
                  targetType={targetType}
                  api={api}
                  targetKey={targetKey}
                  locked={locked}
                  isReply
                  highlightId={highlightId}
                />
              ))}
            </div>
          )}

          {/* 展开更多回复 */}
          {remaining > 0 && (
            <button
              type="button"
              onClick={loadMoreReplies}
              disabled={loadingMore}
              className="mt-2 text-xs font-medium text-brand-600 hover:underline disabled:opacity-50 dark:text-brand-400"
            >
              {loadingMore
                ? '加载中…'
                : `展开更多回复（共 ${comment.replyCount} 条）`}
            </button>
          )}
        </div>
      </div>

      <ConfirmDialog
        open={deleteOpen}
        title="删除评论"
        description="删除后不可恢复，确定要删除这条评论吗？"
        confirmText="删除"
        danger
        loading={remove.isPending}
        onConfirm={() => remove.mutate()}
        onCancel={() => setDeleteOpen(false)}
      />

      <ReportModal
        open={reportOpen}
        targetType={COMMENT_REPORT_TARGET[targetType]}
        targetId={comment.id}
        targetLabel={comment.content.slice(0, 80)}
        onClose={() => setReportOpen(false)}
      />
    </div>
  );
}

/**
 * 通用嵌套评论区：通过适配器对接后端 3 套完全对称的评论与投票接口。
 * 复用于 Post / Question / Answer 三端。
 */
export function CommentSection({
  targetType,
  targetId,
  locked = false,
  highlightId,
}: {
  targetType: CommentTargetType;
  targetId: string;
  /** 锁定时禁用新增评论与回复 */
  locked?: boolean;
  /** 需要高亮定位的评论 ID（深度链接用） */
  highlightId?: string | null;
}) {
  const queryClient = useQueryClient();
  const isLoggedIn = Boolean(useAuthStore((state) => state.accessToken));
  const [sort, setSort] = useState<CommentSort>('oldest');
  const [page, setPage] = useState(1);

  const api = createCommentApi(targetType, targetId);
  const targetKey = ['comments', targetType, targetId, sort, page] as const;

  const { data, isLoading, isError, error } = useQuery({
    queryKey: targetKey,
    queryFn: () => api.list(page, 10, sort),
    enabled: Boolean(targetId),
  });

  const create = useMutation({
    mutationFn: (content: string) => api.create({ content, parentId: null }),
    onSuccess: () => {
      toast.success('评论已发布');
      void queryClient.invalidateQueries({ queryKey: ['comments', targetType, targetId] });
    },
    onError: (err: Error) => toast.error(err.message || '评论失败'),
  });

  const total = data?.total ?? 0;

  return (
    <section className="mt-8" aria-label="评论区">
      <div className="mb-4 flex items-center justify-between">
        <h2 className="flex items-center gap-2 text-base font-semibold text-slate-900 dark:text-slate-100">
          <MessageSquare className="h-4 w-4" />
          评论
          {total > 0 && (
            <span className="text-sm font-normal text-slate-400">({total})</span>
          )}
        </h2>

        <div className="flex items-center gap-1 rounded-lg bg-slate-100 p-0.5 dark:bg-slate-800">
          {SORT_OPTIONS.map((option) => (
            <button
              key={option.value}
              type="button"
              onClick={() => {
                setSort(option.value);
                setPage(1);
              }}
              className={cn(
                'rounded-md px-2.5 py-1 text-xs font-medium transition',
                sort === option.value
                  ? 'bg-white text-slate-900 shadow-xs dark:bg-slate-900 dark:text-slate-100'
                  : 'text-slate-500 hover:text-slate-800 dark:text-slate-400',
              )}
            >
              {option.label}
            </button>
          ))}
        </div>
      </div>

      {/* 主输入框 / 锁定提示 */}
      {locked ? (
        <div className="mb-4 flex items-center gap-2 rounded-lg border border-slate-200 bg-slate-50 px-4 py-3 text-sm text-slate-500 dark:border-slate-700 dark:bg-slate-800/50 dark:text-slate-400">
          <Lock className="h-4 w-4" />
          该内容已被锁定，暂不允许新增评论
        </div>
      ) : isLoggedIn ? (
        <div className="mb-6">
          <CommentComposer
            placeholder="写下你的评论…"
            submitting={create.isPending}
            onSubmit={(content) => create.mutate(content)}
          />
        </div>
      ) : (
        <div className="mb-6 rounded-lg border border-dashed border-slate-300 px-4 py-4 text-center text-sm text-slate-500 dark:border-slate-700 dark:text-slate-400">
          <Link to="/login" className="text-brand-600 hover:underline dark:text-brand-400">
            登录
          </Link>
          后参与评论
        </div>
      )}

      {/* 列表 */}
      {isLoading ? (
        <ListSkeleton rows={3} />
      ) : isError ? (
        <p className="text-sm text-rose-600 dark:text-rose-400">
          {error instanceof Error ? error.message : '评论加载失败'}
        </p>
      ) : !data || data.list.length === 0 ? (
        <EmptyState
          title="还没有评论"
          description="来发表第一条评论吧"
          className="py-8"
        />
      ) : (
        <div className="space-y-4">
          {data.list.map((comment) => (
            <CommentItem
              key={comment.id}
              comment={comment}
              targetType={targetType}
              api={api}
              targetKey={targetKey}
              locked={locked}
              highlightId={highlightId}
            />
          ))}

          {data.total > data.pageSize && (
            <div className="flex justify-center gap-2 pt-4">
              <button
                type="button"
                onClick={() => setPage((p) => Math.max(1, p - 1))}
                disabled={page <= 1}
                className="rounded-lg border border-slate-200 px-3 py-1.5 text-sm text-slate-600 hover:bg-slate-50 disabled:opacity-40 dark:border-slate-700 dark:text-slate-300"
              >
                上一页
              </button>
              <span className="self-center text-sm text-slate-500">
                {page} / {Math.ceil(data.total / data.pageSize)}
              </span>
              <button
                type="button"
                onClick={() => setPage((p) => p + 1)}
                disabled={page >= Math.ceil(data.total / data.pageSize)}
                className="rounded-lg border border-slate-200 px-3 py-1.5 text-sm text-slate-600 hover:bg-slate-50 disabled:opacity-40 dark:border-slate-700 dark:text-slate-300"
              >
                下一页
              </button>
            </div>
          )}
        </div>
      )}
    </section>
  );
}
