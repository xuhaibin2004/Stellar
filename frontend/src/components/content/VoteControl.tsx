import { ChevronDown, ChevronUp } from 'lucide-react';
import { cn } from '@/utils/cn';
import type { VoteState } from '@/types/content';

/**
 * 通用投票控件（回答与三类评论共用）。
 *
 * 交互规则（后端直接返回最新 score 与 myVote，用返回值更新缓存即可）：
 * - 点击已激活的 UP → DELETE .../upvote（取消赞同）
 * - 点击未激活的 UP → POST .../upvote
 * - 点击已激活的 DOWN → DELETE .../downvote（取消反对）
 * - 点击未激活的 DOWN → POST .../downvote（若当前是 UP 则后端切换）
 */
export function VoteControl({
  myVote,
  upvoteCount,
  downvoteCount,
  score,
  onVote,
  disabled = false,
  size = 'md',
}: {
  myVote: VoteState;
  upvoteCount: number;
  downvoteCount: number;
  score: number;
  /** 由调用方决定发起哪个请求 */
  onVote: (direction: 'UP' | 'DOWN') => void;
  disabled?: boolean;
  size?: 'sm' | 'md';
}) {
  const isUp = myVote === 'UP';
  const isDown = myVote === 'DOWN';

  const iconClass = size === 'sm' ? 'h-3.5 w-3.5' : 'h-4 w-4';
  const buttonClass = cn(
    'rounded-md p-1 transition disabled:cursor-not-allowed disabled:opacity-40',
    size === 'sm' ? 'text-xs' : 'text-sm',
  );

  return (
    <div className="inline-flex items-center gap-0.5">
      <button
        type="button"
        onClick={() => onVote('UP')}
        disabled={disabled}
        aria-pressed={isUp}
        aria-label={`赞同（${upvoteCount}）`}
        title={`赞同 ${upvoteCount}`}
        className={cn(
          buttonClass,
          isUp
            ? 'bg-brand-50 text-brand-600 dark:bg-brand-950/60 dark:text-brand-400'
            : 'text-slate-400 hover:bg-slate-100 hover:text-slate-700 dark:hover:bg-slate-800 dark:hover:text-slate-200',
        )}
      >
        <ChevronUp className={iconClass} />
      </button>

      <span
        className={cn(
          'min-w-6 text-center font-medium tabular-nums',
          size === 'sm' ? 'text-xs' : 'text-sm',
          score > 0
            ? 'text-slate-700 dark:text-slate-200'
            : score < 0
              ? 'text-rose-600 dark:text-rose-400'
              : 'text-slate-400',
        )}
        title={`赞同 ${upvoteCount} · 反对 ${downvoteCount}`}
      >
        {score}
      </span>

      <button
        type="button"
        onClick={() => onVote('DOWN')}
        disabled={disabled}
        aria-pressed={isDown}
        aria-label={`反对（${downvoteCount}）`}
        title={`反对 ${downvoteCount}`}
        className={cn(
          buttonClass,
          isDown
            ? 'bg-rose-50 text-rose-600 dark:bg-rose-950/60 dark:text-rose-400'
            : 'text-slate-400 hover:bg-slate-100 hover:text-slate-700 dark:hover:bg-slate-800 dark:hover:text-slate-200',
        )}
      >
        <ChevronDown className={iconClass} />
      </button>
    </div>
  );
}
