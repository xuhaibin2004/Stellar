import type { Id } from '@/types/api';

export interface NotificationLinkTarget {
  type: string;
  actor?: { id: Id } | null;
  postId?: Id | null;
  commentId?: Id | null;
  questionId?: Id | null;
  answerId?: Id | null;
  answerCommentId?: Id | null;
  questionCommentId?: Id | null;
  digestId?: Id | null;
}

/**
 * 与后端 NotificationEmailMapper.resolveTargetPath 同口径的通知跳转解析器。
 *
 * 分支顺序：
 * 1. DIGEST + digestId → /notifications/digests/:digestId
 * 2. questionId → questionCommentId / answerCommentId(+answerId) / 问题(+answerId)
 * 3. FOLLOW_USER + actor.id → /users/:actorId
 * 4. BADGE_EARNED → /badges
 * 5. APPEAL* → /appeals/mine
 * 6. postId → /posts/:postId(+commentId)
 * 7. 兜底 → /notifications
 */
export function resolveNotificationLink(
  notification: NotificationLinkTarget | null | undefined,
): string {
  if (!notification) return '/notifications';

  if (notification.type === 'DIGEST' && notification.digestId) {
    return `/notifications/digests/${notification.digestId}`;
  }

  if (notification.questionId) {
    if (notification.questionCommentId) {
      return `/questions/${notification.questionId}?questionComment=${notification.questionCommentId}`;
    }
    const anchor = notification.answerId
      ? `#answer-${notification.answerId}`
      : '';
    if (notification.answerCommentId) {
      return `/questions/${notification.questionId}?answerComment=${notification.answerCommentId}${anchor}`;
    }
    return `/questions/${notification.questionId}${anchor}`;
  }

  if (notification.type === 'FOLLOW_USER' && notification.actor?.id) {
    return `/users/${notification.actor.id}`;
  }

  if (notification.type === 'BADGE_EARNED') {
    return '/badges';
  }

  if (notification.type.includes('APPEAL')) {
    return '/appeals/mine';
  }

  if (notification.postId) {
    const anchor = notification.commentId
      ? `#comment-${notification.commentId}`
      : '';
    return `/posts/${notification.postId}${anchor}`;
  }

  return '/notifications';
}
