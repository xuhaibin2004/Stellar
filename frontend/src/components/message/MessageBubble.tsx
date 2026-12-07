import { Flag, RotateCcw, Trash2 } from 'lucide-react';
import { Avatar } from '@/components/content/PostCard';
import type { MessagePeerBrief, MessageView } from '@/types/message';
import { formatDateTime } from '@/utils/format';
import { cn } from '@/utils/cn';

const RECALL_WINDOW_MS = 120_000;

/**
 * 判断消息是否在可撤回窗口内（本人发送、状态 NORMAL、120 秒内）。
 */
export function isMessageRecallable(
  message: MessageView,
  isOwn: boolean,
  nowMs: number,
): boolean {
  if (!isOwn || message.status !== 'NORMAL' || message.isRecalled) {
    return false;
  }
  const createdMs = Date.parse(message.createdAt);
  if (Number.isNaN(createdMs)) return false;
  return nowMs - createdMs < RECALL_WINDOW_MS;
}

/** 单条私信气泡：支持已撤回/已删除占位、120 秒撤回、单向删除、举报对方消息。 */
export function MessageBubble({
  message,
  isOwn,
  peer,
  nowMs,
  onRecall,
  onDelete,
  onReport,
  recalling = false,
}: {
  message: MessageView;
  isOwn: boolean;
  peer: MessagePeerBrief;
  nowMs: number;
  onRecall: (message: MessageView) => void;
  onDelete: (message: MessageView) => void;
  onReport?: (message: MessageView) => void;
  recalling?: boolean;
}) {
  const recalled = message.isRecalled || message.status === 'RECALLED';
  const deleted = message.isDeleted || message.status === 'DELETED';
  const canRecall = isMessageRecallable(message, isOwn, nowMs);

  if (recalled || deleted) {
    const placeholder = recalled ? '该消息已撤回' : '该消息已被删除';
    return (
      <div
        data-testid={`message-item-${message.id}`}
        className="group flex items-center justify-center gap-2 py-1.5"
      >
        <span className="rounded-full bg-slate-100 px-3 py-1 text-xs italic text-slate-400 dark:bg-slate-800/80 dark:text-slate-500">
          {placeholder}
        </span>
        <button
          type="button"
          onClick={() => onDelete(message)}
          aria-label="删除"
          title="仅从我的记录中删除"
          className="rounded p-1 text-slate-400 opacity-100 transition hover:bg-slate-100 hover:text-rose-600 sm:opacity-0 sm:group-hover:opacity-100 sm:group-focus-within:opacity-100 dark:hover:bg-slate-800"
        >
          <Trash2 className="h-3.5 w-3.5" />
        </button>
      </div>
    );
  }

  return (
    <div
      data-testid={`message-item-${message.id}`}
      className={cn(
        'group flex items-end gap-2',
        isOwn ? 'flex-row-reverse' : 'flex-row',
      )}
    >
      {!isOwn && (
        <Avatar
          nickname={peer.nickname}
          avatarUrl={peer.avatarUrl}
          size="sm"
        />
      )}

      <div
        className={cn(
          'flex max-w-[75%] flex-col',
          isOwn ? 'items-end' : 'items-start',
        )}
      >
        <div
          className={cn(
            'rounded-2xl px-3.5 py-2 text-sm leading-relaxed whitespace-pre-wrap break-words',
            isOwn
              ? 'rounded-br-sm bg-brand-600 text-white'
              : 'rounded-bl-sm bg-slate-100 text-slate-900 dark:bg-slate-800 dark:text-slate-100',
          )}
        >
          {message.content}
        </div>

        <div
          className={cn(
            'mt-1 flex items-center gap-2 text-[11px] text-slate-400',
            isOwn ? 'flex-row-reverse' : 'flex-row',
          )}
        >
          <time dateTime={message.createdAt}>
            {formatDateTime(message.createdAt)}
          </time>

          <div className="flex items-center gap-1.5 opacity-100 transition sm:opacity-0 sm:group-hover:opacity-100 sm:group-focus-within:opacity-100">
            {canRecall && (
              <button
                type="button"
                onClick={() => onRecall(message)}
                disabled={recalling}
                aria-label="撤回"
                className="inline-flex items-center gap-0.5 rounded px-1.5 py-0.5 text-slate-500 hover:bg-slate-100 hover:text-slate-800 disabled:opacity-50 dark:text-slate-400 dark:hover:bg-slate-800 dark:hover:text-slate-200"
              >
                <RotateCcw className="h-3 w-3" />
                撤回
              </button>
            )}
            {!isOwn && onReport && (
              <button
                type="button"
                onClick={() => onReport(message)}
                aria-label="举报"
                className="inline-flex items-center gap-0.5 rounded px-1.5 py-0.5 text-slate-500 hover:bg-rose-50 hover:text-rose-600 dark:text-slate-400 dark:hover:bg-rose-950/40 dark:hover:text-rose-400"
              >
                <Flag className="h-3 w-3" />
                举报
              </button>
            )}
            <button
              type="button"
              onClick={() => onDelete(message)}
              aria-label="删除"
              className="inline-flex items-center gap-0.5 rounded px-1.5 py-0.5 text-slate-500 hover:bg-rose-50 hover:text-rose-600 dark:text-slate-400 dark:hover:bg-rose-950/40 dark:hover:text-rose-400"
            >
              <Trash2 className="h-3 w-3" />
              删除
            </button>
          </div>
        </div>
      </div>
    </div>
  );
}
