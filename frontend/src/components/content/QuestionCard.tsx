import { Link } from 'react-router-dom';
import { CheckCircle2, Eye, Lock, Pin, Star } from 'lucide-react';
import type { QuestionListItem } from '@/types/content';
import { TagBadge } from './TagBadge';
import { StatusBadge } from './StatusBadge';
import { Avatar } from './PostCard';
import { formatRelative } from '@/utils/format';

/** 问题卡片。 */
export function QuestionCard({
  question,
  showStatus = false,
}: {
  question: QuestionListItem;
  showStatus?: boolean;
}) {
  return (
    <article className="rounded-xl border border-slate-200 bg-white p-4 transition hover:border-slate-300 dark:border-slate-800 dark:bg-slate-900 dark:hover:border-slate-700">
      <div className="flex gap-3">
        {/* 左侧：回答数 / 已解决 */}
        <div className="flex shrink-0 flex-col items-center gap-1.5">
          <div
            className={
              question.isSolved
                ? 'flex h-11 w-11 flex-col items-center justify-center rounded-lg bg-emerald-50 text-emerald-700 dark:bg-emerald-950/50 dark:text-emerald-300'
                : 'flex h-11 w-11 flex-col items-center justify-center rounded-lg bg-slate-100 text-slate-600 dark:bg-slate-800 dark:text-slate-300'
            }
            title={question.isSolved ? '已解决' : '回答数'}
          >
            <span className="text-sm font-semibold leading-none">
              {question.answerCount}
            </span>
            <span className="mt-0.5 text-[10px]">回答</span>
          </div>
          {question.isSolved && (
            <span className="inline-flex items-center gap-0.5 text-[11px] font-medium text-emerald-600 dark:text-emerald-400">
              <CheckCircle2 className="h-3 w-3" />
              已解决
            </span>
          )}
        </div>

        {/* 右侧主体 */}
        <div className="min-w-0 flex-1">
          <div className="mb-1.5 flex flex-wrap items-center gap-2">
            {question.isPinned && (
              <span className="inline-flex items-center gap-1 rounded-full bg-brand-50 px-2 py-0.5 text-xs font-medium text-brand-700 dark:bg-brand-950/60 dark:text-brand-300">
                <Pin className="h-3 w-3" />
                置顶
              </span>
            )}
            {question.isFeatured && (
              <span className="inline-flex items-center gap-1 rounded-full bg-amber-50 px-2 py-0.5 text-xs font-medium text-amber-700 dark:bg-amber-950/60 dark:text-amber-300">
                <Star className="h-3 w-3" />
                加精
              </span>
            )}
            {question.isLocked && (
              <span className="inline-flex items-center gap-1 rounded-full bg-slate-100 px-2 py-0.5 text-xs font-medium text-slate-500 dark:bg-slate-800 dark:text-slate-400">
                <Lock className="h-3 w-3" />
                已锁定
              </span>
            )}
            {showStatus && question.status !== 'PUBLISHED' && (
              <StatusBadge status={question.status} />
            )}
          </div>

          <h2 className="text-base font-semibold leading-snug">
            <Link
              to={`/questions/${question.id}`}
              className="text-slate-900 transition hover:text-brand-600 dark:text-slate-100 dark:hover:text-brand-400"
            >
              {question.title}
            </Link>
          </h2>

          {question.summary && (
            <p className="mt-1.5 line-clamp-2 text-sm text-slate-600 dark:text-slate-400">
              {question.summary}
            </p>
          )}

          {question.tags.length > 0 && (
            <div className="mt-3 flex flex-wrap gap-1.5">
              {question.tags.map((tag) => (
                <TagBadge key={tag.id} id={tag.id} name={tag.name} />
              ))}
            </div>
          )}

          <div className="mt-3 flex flex-wrap items-center gap-x-4 gap-y-2 text-xs text-slate-500 dark:text-slate-400">
            <Link
              to={`/users/${question.author.id}`}
              className="flex items-center gap-1.5 hover:text-slate-800 dark:hover:text-slate-200"
            >
              <Avatar
                nickname={question.author.nickname}
                avatarUrl={question.author.avatarUrl}
              />
              <span className="font-medium">{question.author.nickname}</span>
            </Link>

            {question.board && (
              <Link
                to={`/boards/${question.board.slug}`}
                className="hover:text-brand-600 dark:hover:text-brand-400"
              >
                {question.board.name}
              </Link>
            )}

            <time dateTime={question.createdAt}>
              {formatRelative(question.createdAt)}
            </time>

            <span className="ml-auto flex items-center gap-3">
              <span className="inline-flex items-center gap-1" title="浏览数">
                <Eye className="h-3.5 w-3.5" />
                {question.viewCount}
              </span>
            </span>
          </div>
        </div>
      </div>
    </article>
  );
}
