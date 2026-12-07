import { useEffect, useRef, useState } from 'react';
import { useMutation } from '@tanstack/react-query';
import {
  Eye,
  EyeOff,
  Lock,
  Pin,
  Shield,
  Star,
  Trash2,
  Unlock,
} from 'lucide-react';
import {
  deleteAdminAnswer,
  deleteAdminAnswerComment,
  deleteAdminComment,
  deleteAdminPost,
  deleteAdminQuestion,
  deleteAdminQuestionComment,
  setAdminAnswerHidden,
  setAdminPostFeatured,
  setAdminPostHidden,
  setAdminPostLocked,
  setAdminPostPinned,
  setAdminQuestionFeatured,
  setAdminQuestionHidden,
  setAdminQuestionLocked,
  setAdminQuestionPinned,
} from '@/api/adminContent';
import { ContentModerationModal } from '@/components/admin/ContentModerationModal';
import { useAuthStore } from '@/stores/authStore';
import type { Id } from '@/types/api';
import type { UserRole } from '@/types/auth';
import type { ModerationActionType } from '@/types/admin';
import { MODERATION_ACTION_LABELS } from '@/utils/adminLabels';
import { cn } from '@/utils/cn';
import { toast } from 'sonner';

export type QuickModerationTarget =
  | 'POST'
  | 'QUESTION'
  | 'ANSWER'
  | 'COMMENT'
  | 'ANSWER_COMMENT'
  | 'QUESTION_COMMENT';

/** 前台内容详情页（帖子/问题/回答/三类评论）共用的版主/管理员快捷处置菜单。 */
export function QuickModerationMenu({
  targetType,
  targetId,
  authorRole,
  isPinned = false,
  isFeatured = false,
  isLocked = false,
  isHidden = false,
  compact = false,
  onCompleted,
}: {
  targetType: QuickModerationTarget;
  targetId: Id;
  authorRole: UserRole;
  isPinned?: boolean;
  isFeatured?: boolean;
  isLocked?: boolean;
  isHidden?: boolean;
  compact?: boolean;
  onCompleted?: (action: ModerationActionType) => void;
}) {
  const currentUser = useAuthStore((state) => state.user);
  const [menuOpen, setMenuOpen] = useState(false);
  const [pendingAction, setPendingAction] =
    useState<ModerationActionType | null>(null);
  const menuRef = useRef<HTMLDivElement | null>(null);

  const canModerate = Boolean(
    currentUser &&
      (currentUser.role === 'ADMIN' ||
        (currentUser.role === 'MODERATOR' && authorRole === 'USER')),
  );

  useEffect(() => {
    if (!menuOpen) return;
    const handleOutside = (e: MouseEvent) => {
      if (menuRef.current && !menuRef.current.contains(e.target as Node)) {
        setMenuOpen(false);
      }
    };
    const handleKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') setMenuOpen(false);
    };
    document.addEventListener('mousedown', handleOutside);
    window.addEventListener('keydown', handleKey);
    return () => {
      document.removeEventListener('mousedown', handleOutside);
      window.removeEventListener('keydown', handleKey);
    };
  }, [menuOpen]);

  const mutation = useMutation({
    mutationFn: async (vars: {
      action: ModerationActionType;
      reason: string;
    }) => {
      const { action, reason } = vars;
      if (targetType === 'POST') {
        if (action === 'PIN') return setAdminPostPinned(targetId, true, reason);
        if (action === 'UNPIN')
          return setAdminPostPinned(targetId, false, reason);
        if (action === 'FEATURE')
          return setAdminPostFeatured(targetId, true, reason);
        if (action === 'UNFEATURE')
          return setAdminPostFeatured(targetId, false, reason);
        if (action === 'LOCK')
          return setAdminPostLocked(targetId, true, reason);
        if (action === 'UNLOCK')
          return setAdminPostLocked(targetId, false, reason);
        if (action === 'HIDE')
          return setAdminPostHidden(targetId, true, reason);
        if (action === 'UNHIDE')
          return setAdminPostHidden(targetId, false, reason);
        return deleteAdminPost(targetId, reason);
      }
      if (targetType === 'QUESTION') {
        if (action === 'PIN')
          return setAdminQuestionPinned(targetId, true, reason);
        if (action === 'UNPIN')
          return setAdminQuestionPinned(targetId, false, reason);
        if (action === 'FEATURE')
          return setAdminQuestionFeatured(targetId, true, reason);
        if (action === 'UNFEATURE')
          return setAdminQuestionFeatured(targetId, false, reason);
        if (action === 'LOCK')
          return setAdminQuestionLocked(targetId, true, reason);
        if (action === 'UNLOCK')
          return setAdminQuestionLocked(targetId, false, reason);
        if (action === 'HIDE')
          return setAdminQuestionHidden(targetId, true, reason);
        if (action === 'UNHIDE')
          return setAdminQuestionHidden(targetId, false, reason);
        return deleteAdminQuestion(targetId, reason);
      }
      if (targetType === 'ANSWER') {
        if (action === 'HIDE')
          return setAdminAnswerHidden(targetId, true, reason);
        if (action === 'UNHIDE')
          return setAdminAnswerHidden(targetId, false, reason);
        return deleteAdminAnswer(targetId, reason);
      }
      if (targetType === 'COMMENT') {
        return deleteAdminComment(targetId, reason);
      }
      if (targetType === 'ANSWER_COMMENT') {
        return deleteAdminAnswerComment(targetId, reason);
      }
      return deleteAdminQuestionComment(targetId, reason);
    },
    onSuccess: (_, vars) => {
      toast.success(`已执行「${MODERATION_ACTION_LABELS[vars.action]}」`);
      setPendingAction(null);
      onCompleted?.(vars.action);
    },
    onError: (err: Error) => toast.error(err.message || '管理员处置失败'),
  });

  if (!canModerate) return null;

  const isPostOrQuestion =
    targetType === 'POST' || targetType === 'QUESTION';
  const isAnswer = targetType === 'ANSWER';

  // 评论类仅支持直接管理删除
  if (!isPostOrQuestion && !isAnswer) {
    return (
      <>
        <button
          type="button"
          onClick={() => setPendingAction('DELETE')}
          className="inline-flex items-center gap-1 text-xs text-amber-600 hover:text-rose-600 dark:text-amber-400"
        >
          <Shield className="h-3.5 w-3.5" />
          管理删除
        </button>

        <ContentModerationModal
          open={pendingAction !== null}
          title="管理员删除评论"
          description="删除后该评论及楼中楼回复将被清理，并记入治理审计。"
          danger
          confirmText="确认删除"
          loading={mutation.isPending}
          onConfirm={(reason) =>
            mutation.mutate({ action: 'DELETE', reason })
          }
          onCancel={() => setPendingAction(null)}
        />
      </>
    );
  }

  const menuActions: {
    action: ModerationActionType;
    label: string;
    icon: React.ReactNode;
    danger?: boolean;
  }[] = [
    ...(isPostOrQuestion
      ? [
          {
            action: (isPinned ? 'UNPIN' : 'PIN') as ModerationActionType,
            label: isPinned ? '取消置顶' : '置顶',
            icon: <Pin className="h-3.5 w-3.5" />,
          },
          {
            action: (isFeatured ? 'UNFEATURE' : 'FEATURE') as ModerationActionType,
            label: isFeatured ? '取消加精' : '加精',
            icon: <Star className="h-3.5 w-3.5" />,
          },
          {
            action: (isLocked ? 'UNLOCK' : 'LOCK') as ModerationActionType,
            label: isLocked ? '解锁' : '锁定',
            icon: isLocked ? (
              <Unlock className="h-3.5 w-3.5" />
            ) : (
              <Lock className="h-3.5 w-3.5" />
            ),
          },
        ]
      : []),
    {
      action: (isHidden ? 'UNHIDE' : 'HIDE') as ModerationActionType,
      label: isHidden ? '恢复显示' : '隐藏',
      icon: isHidden ? (
        <Eye className="h-3.5 w-3.5" />
      ) : (
        <EyeOff className="h-3.5 w-3.5" />
      ),
    },
    {
      action: 'DELETE',
      label: '管理员删除',
      icon: <Trash2 className="h-3.5 w-3.5" />,
      danger: true,
    },
  ];

  return (
    <div className="relative" ref={menuRef}>
      <button
        type="button"
        onClick={() => setMenuOpen((prev) => !prev)}
        aria-expanded={menuOpen}
        className={cn(
          'inline-flex items-center gap-1 rounded-lg border border-amber-300 bg-amber-50 font-medium text-amber-800 hover:bg-amber-100 dark:border-amber-800 dark:bg-amber-950/40 dark:text-amber-300 dark:hover:bg-amber-950/70',
          compact ? 'px-2.5 py-1 text-xs' : 'px-3 py-1.5 text-sm',
        )}
      >
        <Shield className={compact ? 'h-3.5 w-3.5' : 'h-4 w-4'} />
        管理员处置
      </button>

      {menuOpen && (
        <div className="absolute right-0 z-30 mt-1.5 w-40 overflow-hidden rounded-xl border border-slate-200 bg-white py-1 shadow-lg dark:border-slate-700 dark:bg-slate-900">
          <p className="px-3 py-1 text-[11px] font-medium text-slate-400">
            治理快捷动作
          </p>
          {menuActions.map((item) => (
            <button
              key={item.action}
              type="button"
              onClick={() => {
                setMenuOpen(false);
                setPendingAction(item.action);
              }}
              className={cn(
                'flex w-full items-center gap-2 px-3 py-1.5 text-left text-xs font-medium',
                item.danger
                  ? 'text-rose-600 hover:bg-rose-50 dark:text-rose-400 dark:hover:bg-rose-950/40'
                  : 'text-slate-700 hover:bg-slate-50 dark:text-slate-200 dark:hover:bg-slate-800',
              )}
            >
              {item.icon}
              {item.label}
            </button>
          ))}
        </div>
      )}

      <ContentModerationModal
        open={pendingAction !== null}
        title={
          pendingAction
            ? `管理员处置 · ${MODERATION_ACTION_LABELS[pendingAction]}`
            : ''
        }
        description={
          pendingAction === 'DELETE'
            ? '删除后内容将不可访问，并同步记录治理审计日志。'
            : undefined
        }
        danger={pendingAction === 'DELETE'}
        confirmText={
          pendingAction
            ? `确认${MODERATION_ACTION_LABELS[pendingAction]}`
            : '确认'
        }
        loading={mutation.isPending}
        onConfirm={(reason) => {
          if (!pendingAction) return;
          mutation.mutate({ action: pendingAction, reason });
        }}
        onCancel={() => setPendingAction(null)}
      />
    </div>
  );
}
