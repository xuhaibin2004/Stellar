import { useEffect, useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  AlertTriangle,
  Edit,
  Eye,
  Flag,
  Heart,
  Lock,
  MessageSquare,
  Pin,
  Scale,
  Send,
  Star,
  Trash2,
} from 'lucide-react';
import {
  deletePost,
  favoritePost,
  getPost,
  getPostInteractions,
  getRelatedPosts,
  likePost,
  publishPost,
  unfavoritePost,
  unlikePost,
} from '@/api/post';
import { MarkdownViewer } from '@/components/markdown/MarkdownViewer';
import { CommentSection } from '@/components/comment/CommentSection';
import { TagBadge } from '@/components/content/TagBadge';
import { StatusBadge } from '@/components/content/StatusBadge';
import { Avatar } from '@/components/content/PostCard';
import { ConfirmDialog } from '@/components/common/ConfirmDialog';
import { ReportModal } from '@/components/report/ReportModal';
import { CreateAppealModal } from '@/components/appeal/CreateAppealModal';
import { QuickModerationMenu } from '@/components/admin/QuickModerationMenu';
import { DetailSkeleton, ErrorState } from '@/components/common/LoadingSkeleton';
import { useAuthStore } from '@/stores/authStore';
import { formatDateTime, isDifferentTime } from '@/utils/format';
import { cn } from '@/utils/cn';
import { toast } from 'sonner';

/** 帖子详情页：/posts/:id（支持 #comment-:id 锚点定位）。 */
export function PostDetailPage() {
  const { id = '' } = useParams();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const currentUser = useAuthStore((state) => state.user);
  const isLoggedIn = Boolean(useAuthStore((state) => state.accessToken));
  const [deleteOpen, setDeleteOpen] = useState(false);
  const [reportOpen, setReportOpen] = useState(false);
  const [appealOpen, setAppealOpen] = useState(false);
  const [highlightCommentId, setHighlightCommentId] = useState<string | null>(null);

  const detail = useQuery({
    queryKey: ['post', id],
    queryFn: () => getPost(id),
    enabled: Boolean(id),
  });

  const interactions = useQuery({
    queryKey: ['post-interactions', id],
    queryFn: () => getPostInteractions(id),
    enabled: Boolean(id),
  });

  const related = useQuery({
    queryKey: ['post-related', id],
    queryFn: () => getRelatedPosts(id, 5),
    enabled: Boolean(id),
    staleTime: 60_000,
  });

  const post = detail.data;
  const isAuthor = Boolean(post && currentUser?.id === post.author.id);

  // #comment-:id 锚点定位
  useEffect(() => {
    const hash = window.location.hash;
    if (!hash.startsWith('#comment-')) return;
    const commentId = hash.replace('#comment-', '');
    setHighlightCommentId(commentId);

    // 等评论列表渲染后再滚动
    const timer = window.setTimeout(() => {
      const el = document.getElementById(`comment-${commentId}`);
      if (el) {
        el.scrollIntoView({ behavior: 'smooth', block: 'center' });
        el.classList.add('anchor-highlight');
      }
    }, 500);
    return () => window.clearTimeout(timer);
  }, [id, detail.data]);

  const invalidate = () => {
    void queryClient.invalidateQueries({ queryKey: ['post', id] });
    void queryClient.invalidateQueries({ queryKey: ['post-interactions', id] });
  };

  const like = useMutation({
    mutationFn: () => {
      const liked = interactions.data?.liked ?? false;
      return liked ? unlikePost(id) : likePost(id);
    },
    onSuccess: () => invalidate(),
    onError: (error: Error) => toast.error(error.message || '操作失败'),
  });

  const favorite = useMutation({
    mutationFn: () => {
      const favorited = interactions.data?.favorited ?? false;
      return favorited ? unfavoritePost(id) : favoritePost(id);
    },
    onSuccess: () => {
      invalidate();
      toast.success(interactions.data?.favorited ? '已取消收藏' : '已收藏');
    },
    onError: (error: Error) => toast.error(error.message || '操作失败'),
  });

  const publish = useMutation({
    mutationFn: () => publishPost(id),
    onSuccess: () => {
      toast.success('已发布');
      invalidate();
    },
    onError: (error: Error) => toast.error(error.message || '发布失败'),
  });

  const remove = useMutation({
    mutationFn: () => deletePost(id),
    onSuccess: () => {
      toast.success('帖子已删除');
      navigate('/me/content', { replace: true });
    },
    onError: (error: Error) => toast.error(error.message || '删除失败'),
  });

  if (detail.isLoading) return <DetailSkeleton />;
  if (detail.isError || !post) {
    return (
      <ErrorState
        message={
          detail.error instanceof Error ? detail.error.message : '帖子不存在或已删除'
        }
        onRetry={() => void detail.refetch()}
      />
    );
  }

  const liked = interactions.data?.liked ?? false;
  const favorited = interactions.data?.favorited ?? false;
  const likeCount = interactions.data?.likeCount ?? post.likeCount;
  const favoriteCount = interactions.data?.favoriteCount ?? post.favoriteCount;

  return (
    <div className="grid gap-6 lg:grid-cols-[1fr_280px]">
      <div className="min-w-0">
        {/* 状态横幅：草稿 / 待审 / 驳回（仅作者可见） */}
        {isAuthor && post.status !== 'PUBLISHED' && (
          <div
            className={cn(
              'mb-4 rounded-xl border p-4',
              post.status === 'REJECTED'
                ? 'border-rose-200 bg-rose-50 dark:border-rose-900/50 dark:bg-rose-950/30'
                : post.status === 'PENDING'
                  ? 'border-amber-200 bg-amber-50 dark:border-amber-900/50 dark:bg-amber-950/30'
                  : 'border-slate-200 bg-slate-50 dark:border-slate-700 dark:bg-slate-800/50',
            )}
          >
            <div className="flex flex-wrap items-center gap-2">
              <StatusBadge status={post.status} />
              {post.status === 'PENDING' && (
                <span className="text-sm text-slate-600 dark:text-slate-300">
                  帖子正在审核中，通过后对所有人可见
                </span>
              )}
            </div>

            {post.status === 'REJECTED' && (
              <div className="mt-3">
                <p className="flex items-start gap-1.5 text-sm text-rose-700 dark:text-rose-300">
                  <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0" />
                  <span>
                    审核未通过原因：{post.reviewNote ?? '未提供原因'}
                  </span>
                </p>
                <div className="mt-3 flex flex-wrap items-center gap-2">
                  <Link
                    to={`/posts/${post.id}/edit`}
                    className="inline-block rounded-lg bg-rose-600 px-3 py-1.5 text-sm font-medium text-white hover:bg-rose-700"
                  >
                    修改后重新发布
                  </Link>
                  <button
                    type="button"
                    onClick={() => setAppealOpen(true)}
                    className="inline-flex items-center gap-1 rounded-lg border border-rose-300 bg-white px-3 py-1.5 text-sm font-medium text-rose-700 hover:bg-rose-50 dark:border-rose-800 dark:bg-slate-900 dark:text-rose-300"
                  >
                    <Scale className="h-3.5 w-3.5" />
                    去申诉
                  </button>
                </div>
              </div>
            )}

            {post.status === 'DRAFT' && (
              <div className="mt-3">
                <p className="text-sm text-slate-600 dark:text-slate-300">
                  这是一篇草稿，仅你可见。
                </p>
                <button
                  type="button"
                  onClick={() => publish.mutate()}
                  disabled={publish.isPending}
                  className="mt-2 inline-flex items-center gap-1.5 rounded-lg bg-brand-600 px-3 py-1.5 text-sm font-medium text-white hover:bg-brand-700 disabled:opacity-50"
                >
                  <Send className="h-3.5 w-3.5" />
                  {publish.isPending ? '发布中…' : '立即发布'}
                </button>
              </div>
            )}
          </div>
        )}

        {/* 主体 */}
        <article className="rounded-xl border border-slate-200 bg-white p-6 dark:border-slate-800 dark:bg-slate-900">
          {/* 标记 */}
          <div className="mb-3 flex flex-wrap items-center gap-2">
            {post.isPinned && (
              <span className="inline-flex items-center gap-1 rounded-full bg-brand-50 px-2 py-0.5 text-xs font-medium text-brand-700 dark:bg-brand-950/60 dark:text-brand-300">
                <Pin className="h-3 w-3" />
                置顶
              </span>
            )}
            {post.isFeatured && (
              <span className="inline-flex items-center gap-1 rounded-full bg-amber-50 px-2 py-0.5 text-xs font-medium text-amber-700 dark:bg-amber-950/60 dark:text-amber-300">
                <Star className="h-3 w-3" />
                加精
              </span>
            )}
            {post.isLocked && (
              <span className="inline-flex items-center gap-1 rounded-full bg-slate-100 px-2 py-0.5 text-xs font-medium text-slate-500 dark:bg-slate-800 dark:text-slate-400">
                <Lock className="h-3 w-3" />
                已锁定
              </span>
            )}
            {post.board && (
              <Link
                to={`/boards/${post.board.slug}`}
                className="text-xs text-brand-600 hover:underline dark:text-brand-400"
              >
                {post.board.name}
              </Link>
            )}
          </div>

          <h1 className="text-2xl font-bold leading-snug text-slate-900 dark:text-slate-100">
            {post.title}
          </h1>

          {/* 作者与时间 */}
          <div className="mt-4 flex flex-wrap items-center gap-3 text-sm">
            <Link
              to={`/users/${post.author.id}`}
              className="flex items-center gap-2 hover:text-brand-600"
            >
              <Avatar
                nickname={post.author.nickname}
                avatarUrl={post.author.avatarUrl}
                size="md"
              />
              <span className="font-medium text-slate-800 dark:text-slate-200">
                {post.author.nickname}
              </span>
            </Link>
            <time dateTime={post.createdAt} className="text-slate-400">
              发布于 {formatDateTime(post.publishedAt ?? post.createdAt)}
            </time>
            {isDifferentTime(post.lastEditedAt, post.createdAt) && (
              <time dateTime={post.lastEditedAt!} className="text-slate-400">
                编辑于 {formatDateTime(post.lastEditedAt)}
              </time>
            )}
            <span className="ml-auto inline-flex items-center gap-1 text-slate-400">
              <Eye className="h-4 w-4" />
              {post.viewCount}
            </span>
          </div>

          {/* 标签 */}
          {post.tags.length > 0 && (
            <div className="mt-4 flex flex-wrap gap-1.5">
              {post.tags.map((tag) => (
                <TagBadge key={tag.id} id={tag.id} name={tag.name} />
              ))}
            </div>
          )}

          {/* 正文 */}
          <div className="mt-6 border-t border-slate-100 pt-6 dark:border-slate-800">
            <MarkdownViewer content={post.contentMarkdown} />
          </div>

          {/* 互动栏 */}
          <div className="mt-6 flex flex-wrap items-center gap-3 border-t border-slate-100 pt-4 dark:border-slate-800">
            <button
              type="button"
              onClick={() => like.mutate()}
              disabled={!isLoggedIn || like.isPending || isAuthor}
              title={isAuthor ? '不能给自己的帖子点赞' : undefined}
              className={cn(
                'inline-flex items-center gap-1.5 rounded-lg border px-3 py-1.5 text-sm font-medium transition disabled:cursor-not-allowed disabled:opacity-50',
                liked
                  ? 'border-rose-200 bg-rose-50 text-rose-600 dark:border-rose-900/50 dark:bg-rose-950/40 dark:text-rose-400'
                  : 'border-slate-200 text-slate-600 hover:bg-slate-50 dark:border-slate-700 dark:text-slate-300 dark:hover:bg-slate-800',
              )}
            >
              <Heart className={cn('h-4 w-4', liked && 'fill-current')} />
              {likeCount}
            </button>

            <button
              type="button"
              onClick={() => favorite.mutate()}
              disabled={!isLoggedIn || favorite.isPending}
              className={cn(
                'inline-flex items-center gap-1.5 rounded-lg border px-3 py-1.5 text-sm font-medium transition disabled:cursor-not-allowed disabled:opacity-50',
                favorited
                  ? 'border-amber-200 bg-amber-50 text-amber-700 dark:border-amber-900/50 dark:bg-amber-950/40 dark:text-amber-300'
                  : 'border-slate-200 text-slate-600 hover:bg-slate-50 dark:border-slate-700 dark:text-slate-300 dark:hover:bg-slate-800',
              )}
            >
              <Star className={cn('h-4 w-4', favorited && 'fill-current')} />
              {favoriteCount}
            </button>

            <span className="inline-flex items-center gap-1.5 text-sm text-slate-500">
              <MessageSquare className="h-4 w-4" />
              {post.commentCount}
            </span>

            <div className="ml-auto flex flex-wrap items-center gap-2">
              {isLoggedIn && !isAuthor && (
                <button
                  type="button"
                  onClick={() => setReportOpen(true)}
                  className="inline-flex items-center gap-1.5 rounded-lg border border-slate-200 px-3 py-1.5 text-sm text-slate-600 hover:bg-slate-50 hover:text-rose-600 dark:border-slate-700 dark:text-slate-300 dark:hover:bg-slate-800"
                >
                  <Flag className="h-4 w-4" />
                  举报
                </button>
              )}

              <QuickModerationMenu
                targetType="POST"
                targetId={post.id}
                authorRole={post.author.role}
                isPinned={post.isPinned}
                isFeatured={post.isFeatured}
                isLocked={post.isLocked}
                isHidden={post.status === 'HIDDEN'}
                onCompleted={(action) => {
                  if (action === 'DELETE' || action === 'HIDE') {
                    navigate('/', { replace: true });
                    return;
                  }
                  invalidate();
                }}
              />

              {isAuthor && (
                <>
                  <Link
                    to={`/posts/${post.id}/edit`}
                    className="inline-flex items-center gap-1.5 rounded-lg border border-slate-200 px-3 py-1.5 text-sm text-slate-600 hover:bg-slate-50 dark:border-slate-700 dark:text-slate-300 dark:hover:bg-slate-800"
                  >
                    <Edit className="h-4 w-4" />
                    编辑
                  </Link>
                  <button
                    type="button"
                    onClick={() => setDeleteOpen(true)}
                    className="inline-flex items-center gap-1.5 rounded-lg border border-slate-200 px-3 py-1.5 text-sm text-rose-600 hover:bg-rose-50 dark:border-slate-700 dark:hover:bg-rose-950/40"
                  >
                    <Trash2 className="h-4 w-4" />
                    删除
                  </button>
                </>
              )}
            </div>
          </div>
        </article>

        {/* 评论区 */}
        <CommentSection
          targetType="post"
          targetId={id}
          locked={post.isLocked}
          highlightId={highlightCommentId}
        />
      </div>

      {/* 侧边栏：相关推荐 */}
      <aside className="space-y-4">
        <div className="rounded-xl border border-slate-200 bg-white p-4 dark:border-slate-800 dark:bg-slate-900">
          <h2 className="mb-3 text-sm font-semibold text-slate-900 dark:text-slate-100">
            相关推荐
          </h2>
          {related.isLoading ? (
            <p className="text-sm text-slate-400">加载中…</p>
          ) : (related.data ?? []).length === 0 ? (
            <p className="text-sm text-slate-400">暂无相关内容</p>
          ) : (
            <ul className="space-y-2.5">
              {(related.data ?? []).map((item) => (
                <li key={item.id}>
                  <Link
                    to={`/posts/${item.id}`}
                    className="block text-sm text-slate-700 hover:text-brand-600 dark:text-slate-300 dark:hover:text-brand-400"
                  >
                    <span className="line-clamp-2">{item.title}</span>
                    <span className="mt-0.5 block text-xs text-slate-400">
                      {item.author.nickname} · {item.likeCount} 赞
                    </span>
                  </Link>
                </li>
              ))}
            </ul>
          )}
        </div>
      </aside>

      <ConfirmDialog
        open={deleteOpen}
        title="删除帖子"
        description="删除后不可恢复，确定要删除这篇帖子吗？"
        confirmText="删除"
        danger
        loading={remove.isPending}
        onConfirm={() => remove.mutate()}
        onCancel={() => setDeleteOpen(false)}
      />

      <ReportModal
        open={reportOpen}
        targetType="POST"
        targetId={post.id}
        targetLabel={post.title}
        onClose={() => setReportOpen(false)}
      />

      <CreateAppealModal
        open={appealOpen}
        initialValues={{
          appealType: 'CONTENT_REJECT',
          targetType: 'POST',
          targetId: post.id,
        }}
        onClose={() => setAppealOpen(false)}
      />
    </div>
  );
}
