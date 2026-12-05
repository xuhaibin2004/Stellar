import { cn } from '@/utils/cn';
import type { ContentStatus } from '@/types/content';
import { CheckCircle2, Clock, FileEdit, XCircle } from 'lucide-react';

/** 内容状态徽章：区分草稿 / 待审 / 驳回 / 已发布。 */
export function StatusBadge({ status }: { status: ContentStatus }) {
  const config: Record<
    string,
    { label: string; className: string; icon: typeof CheckCircle2 }
  > = {
    PUBLISHED: {
      label: '已发布',
      className:
        'bg-emerald-50 text-emerald-700 dark:bg-emerald-950/50 dark:text-emerald-300',
      icon: CheckCircle2,
    },
    DRAFT: {
      label: '草稿',
      className:
        'bg-slate-100 text-slate-600 dark:bg-slate-800 dark:text-slate-300',
      icon: FileEdit,
    },
    PENDING: {
      label: '待审核',
      className:
        'bg-amber-50 text-amber-700 dark:bg-amber-950/50 dark:text-amber-300',
      icon: Clock,
    },
    REJECTED: {
      label: '未通过',
      className: 'bg-rose-50 text-rose-700 dark:bg-rose-950/50 dark:text-rose-300',
      icon: XCircle,
    },
    HIDDEN: {
      label: '已隐藏',
      className:
        'bg-slate-100 text-slate-500 dark:bg-slate-800 dark:text-slate-400',
      icon: XCircle,
    },
  };

  const item = config[status] ?? config.PUBLISHED;
  const Icon = item.icon;

  return (
    <span
      className={cn(
        'inline-flex items-center gap-1 rounded-full px-2 py-0.5 text-xs font-medium',
        item.className,
      )}
    >
      <Icon className="h-3 w-3" />
      {item.label}
    </span>
  );
}
