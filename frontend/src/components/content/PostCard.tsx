import { Link } from 'react-router-dom';
import {
  Eye,
  Heart,
  Lock,
  MessageSquare,
  Pin,
  Sparkles,
  Star,
} from 'lucide-react';
import type { PostListItem, RecommendedPost } from '@/types/content';
import { TagBadge } from './TagBadge';
import { StatusBadge } from './StatusBadge';
import { resolveAssetUrl } from '@/utils/asset';
import { formatRelative } from '@/utils/format';
import { cn } from '@/utils/cn';

/** 作者头像（无头像时用昵称首字）。 */
export function Avatar({
  nickname,
  avatarUrl,
  size = 'sm',
}: {
  nickname: string;
  avatarUrl?: string | null;
  size?: 'sm' | 'md' | 'lg';
}) {
  const sizeClass =
    size === 'lg' ? 'h-16 w-16 text-xl' : size === 'md' ? 'h-10 w-10 text-sm' : 'h-7 w-7 text-xs';
  const url = resolveAssetUrl(avatarUrl);

  if (url) {
    return (
      <img
        src={url}
        alt={nickname}
        className={cn('shrink-0 rounded-full object-cover', sizeClass)}
      />
    );
  }

  return (
    <span
      className={cn(
        'flex shrink-0 items-center justify-center rounded-full bg-brand-100 font-semibold text-brand-700 dark:bg-brand-950 dark:text-brand-300',
        sizeClass,
      )}
    >
      {nickname.slice(0, 1)}
    </span>
  );
}

/** 帖子卡片。 */
export function PostCard({
  post,
  showStatus = false,
}: {
  post: PostListItem | RecommendedPost;
  showStatus?: boolean;
}) {
  const reasonText = (post as RecommendedPost).reasonText;

  return (
    <article className="rounded-xl border border-slate-200 bg-white p-4 transition hover:border-slate-300 dark:border-slate-800 dark:bg-slate-900 dark:hover:border-slate-700">
      {/* 顶部：置顶 / 加精 / 状态 / 推荐理由 */}
      <div className="mb-2 flex flex-wrap items-center gap-2">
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
        {showStatus && post.status !== 'PUBLISHED' && (
          <StatusBadge status={post.status} />
        )}
        {reasonText && (
          <span className="inline-flex items-center gap-1 rounded-full bg-violet-50 px-2 py-0.5 text-xs font-medium text-violet-700 dark:bg-violet-950/60 dark:text-violet-300">
            <Sparkles className="h-3 w-3" />
            {reasonText}
          </span>
        )}
      </div>

      {/* 标题 */}
      <h2 className="text-base font-semibold leading-snug">
        <Link
          to={`/posts/${post.id}`}
          className="text-slate-900 transition hover:text-brand-600 dark:text-slate-100 dark:hover:text-brand-400"
        >
          {post.title}
        </Link>
      </h2>

      {/* 摘要 */}
      {post.summary && (
        <p className="mt-1.5 line-clamp-2 text-sm text-slate-600 dark:text-slate-400">
          {post.summary}
        </p>
      )}

      {/* 标签 */}
      {post.tags.length > 0 && (
        <div className="mt-3 flex flex-wrap gap-1.5">
          {post.tags.map((tag) => (
            <TagBadge key={tag.id} id={tag.id} name={tag.name} />
          ))}
        </div>
      )}

      {/* 底部元信息 */}
      <div className="mt-3 flex flex-wrap items-center gap-x-4 gap-y-2 text-xs text-slate-500 dark:text-slate-400">
        <Link
          to={`/users/${post.author.id}`}
          className="flex items-center gap-1.5 hover:text-slate-800 dark:hover:text-slate-200"
        >
          <Avatar nickname={post.author.nickname} avatarUrl={post.author.avatarUrl} />
          <span className="font-medium">{post.author.nickname}</span>
        </Link>

        {post.board && (
          <Link
            to={`/boards/${post.board.slug}`}
            className="hover:text-brand-600 dark:hover:text-brand-400"
          >
            {post.board.name}
          </Link>
        )}

        <time dateTime={post.publishedAt ?? post.createdAt}>
          {formatRelative(post.publishedAt ?? post.createdAt)}
        </time>

        <span className="ml-auto flex items-center gap-3">
          <span className="inline-flex items-center gap-1" title="浏览数">
            <Eye className="h-3.5 w-3.5" />
            {post.viewCount}
          </span>
          <span className="inline-flex items-center gap-1" title="点赞数">
            <Heart className="h-3.5 w-3.5" />
            {post.likeCount}
          </span>
          <span className="inline-flex items-center gap-1" title="评论数">
            <MessageSquare className="h-3.5 w-3.5" />
            {post.commentCount}
          </span>
        </span>
      </div>
    </article>
  );
}
