import { Link, useNavigate } from 'react-router-dom';
import {
  AtSign,
  Award,
  Check,
  CheckCircle2,
  Heart,
  HelpCircle,
  Inbox,
  MessageSquare,
  ShieldAlert,
  UserPlus,
} from 'lucide-react';
import { Avatar } from '@/components/content/PostCard';
import type { Id } from '@/types/api';
import type { NotificationResponse } from '@/types/notification';
import { resolveNotificationLink } from '@/utils/notificationLink';
import { formatRelative } from '@/utils/format';
import { cn } from '@/utils/cn';

function getNotificationMeta(type: string) {
  switch (type) {
    case 'MENTION':
      return {
        icon: AtSign,
        badgeClass:
          'bg-violet-100 text-violet-600 dark:bg-violet-950/60 dark:text-violet-300',
      };
    case 'COMMENT_POST':
    case 'REPLY_COMMENT':
    case 'ANSWER_COMMENT':
    case 'REPLY_ANSWER_COMMENT':
    case 'COMMENT_QUESTION':
    case 'REPLY_QUESTION_COMMENT':
      return {
        icon: MessageSquare,
        badgeClass:
          'bg-blue-100 text-blue-600 dark:bg-blue-950/60 dark:text-blue-300',
      };
    case 'LIKE_POST':
    case 'FAVORITE_POST':
    case 'VOTE_ANSWER':
    case 'VOTE_ANSWER_COMMENT':
    case 'VOTE_QUESTION_COMMENT':
    case 'VOTE_POST_COMMENT':
      return {
        icon: Heart,
        badgeClass:
          'bg-rose-100 text-rose-600 dark:bg-rose-950/60 dark:text-rose-300',
      };
    case 'ANSWER_QUESTION':
      return {
        icon: HelpCircle,
        badgeClass:
          'bg-emerald-100 text-emerald-600 dark:bg-emerald-950/60 dark:text-emerald-300',
      };
    case 'ACCEPT_ANSWER':
      return {
        icon: CheckCircle2,
        badgeClass:
          'bg-emerald-100 text-emerald-600 dark:bg-emerald-950/60 dark:text-emerald-300',
      };
    case 'FOLLOW_USER':
      return {
        icon: UserPlus,
        badgeClass:
          'bg-sky-100 text-sky-600 dark:bg-sky-950/60 dark:text-sky-300',
      };
    case 'BADGE_EARNED':
      return {
        icon: Award,
        badgeClass:
          'bg-amber-100 text-amber-600 dark:bg-amber-950/60 dark:text-amber-300',
      };
    case 'DIGEST':
      return {
        icon: Inbox,
        badgeClass:
          'bg-indigo-100 text-indigo-600 dark:bg-indigo-950/60 dark:text-indigo-300',
      };
    default:
      return {
        icon: ShieldAlert,
        badgeClass:
          'bg-slate-100 text-slate-600 dark:bg-slate-800 dark:text-slate-300',
      };
  }
}

/** 单条通知卡片：未读态高亮、类型图标、点击标已读并跳转目标页。 */
export function NotificationItemCard({
  notification,
  onMarkRead,
  onNavigateBefore,
}: {
  notification: NotificationResponse;
  onMarkRead?: (id: Id) => Promise<unknown> | void;
  onNavigateBefore?: (notification: NotificationResponse) => Promise<void> | void;
}) {
  const navigate = useNavigate();
  const meta = getNotificationMeta(notification.type);
  const Icon = meta.icon;
  const target = resolveNotificationLink(notification);

  const handleOpen = async () => {
    if (onNavigateBefore) {
      await onNavigateBefore(notification);
    } else if (!notification.isRead && onMarkRead) {
      await onMarkRead(notification.id);
    }
    navigate(target);
  };

  return (
    <div
      role="button"
      tabIndex={0}
      onClick={() => void handleOpen()}
      onKeyDown={(e) => {
        if (e.key === 'Enter' || e.key === ' ') {
          e.preventDefault();
          void handleOpen();
        }
      }}
      className={cn(
        'group flex cursor-pointer items-start gap-3 rounded-xl border p-4 transition',
        notification.isRead
          ? 'border-slate-200 bg-white hover:border-slate-300 dark:border-slate-800 dark:bg-slate-900 dark:hover:border-slate-700'
          : 'border-brand-200 bg-brand-50/50 hover:border-brand-300 dark:border-brand-900/60 dark:bg-brand-950/25 dark:hover:border-brand-800',
      )}
    >
      {/* 未读指示点 */}
      <span
        aria-label={notification.isRead ? '已读' : '未读'}
        className={cn(
          'mt-2 h-2 w-2 shrink-0 rounded-full',
          notification.isRead ? 'bg-transparent' : 'bg-brand-600',
        )}
      />

      {/* 触发者头像或类型图标 */}
      <div className="relative shrink-0">
        {notification.actor ? (
          <Link
            to={`/users/${notification.actor.id}`}
            onClick={(e) => e.stopPropagation()}
            className="block"
          >
            <Avatar
              nickname={notification.actor.nickname}
              avatarUrl={notification.actor.avatarUrl}
              size="md"
            />
          </Link>
        ) : (
          <span
            className={cn(
              'flex h-10 w-10 items-center justify-center rounded-full',
              meta.badgeClass,
            )}
          >
            <Icon className="h-4 w-4" />
          </span>
        )}
        {notification.actor && (
          <span
            className={cn(
              'absolute -right-1 -bottom-1 flex h-5 w-5 items-center justify-center rounded-full ring-2 ring-white dark:ring-slate-900',
              meta.badgeClass,
            )}
          >
            <Icon className="h-3 w-3" />
          </span>
        )}
      </div>

      {/* 内容与时间 */}
      <div className="min-w-0 flex-1">
        <p
          className={cn(
            'text-sm leading-relaxed break-words',
            notification.isRead
              ? 'text-slate-700 dark:text-slate-300'
              : 'font-medium text-slate-900 dark:text-slate-100',
          )}
        >
          {notification.content}
        </p>
        <div className="mt-1.5 flex flex-wrap items-center gap-3 text-xs text-slate-400">
          <time dateTime={notification.createdAt}>
            {formatRelative(notification.createdAt)}
          </time>
        </div>
      </div>

      {/* 单条标已读按钮 */}
      {!notification.isRead && onMarkRead && (
        <button
          type="button"
          onClick={(e) => {
            e.stopPropagation();
            void onMarkRead(notification.id);
          }}
          title="标为已读"
          aria-label="标为已读"
          className="shrink-0 rounded-lg border border-slate-200 bg-white px-2.5 py-1 text-xs font-medium text-slate-600 opacity-90 transition hover:bg-slate-50 group-hover:opacity-100 dark:border-slate-700 dark:bg-slate-800 dark:text-slate-300 dark:hover:bg-slate-700"
        >
          <span className="inline-flex items-center gap-1">
            <Check className="h-3.5 w-3.5" />
            已读
          </span>
        </button>
      )}
    </div>
  );
}
