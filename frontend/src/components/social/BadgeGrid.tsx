import {
  Award,
  CheckCircle2,
  Crown,
  Flame,
  Heart,
  HelpCircle,
  Lock,
  MessageSquare,
  PenTool,
  Shield,
  Sparkles,
  Sprout,
  Star,
  Trophy,
  Users,
  type LucideIcon,
} from 'lucide-react';
import type { BadgeView } from '@/types/growth';
import { formatDate } from '@/utils/format';
import { cn } from '@/utils/cn';

const ICON_MAP: Record<string, LucideIcon> = {
  seed: Sprout,
  sprout: Sprout,
  question: HelpCircle,
  help: HelpCircle,
  handshake: Users,
  users: Users,
  check: CheckCircle2,
  pen: PenTool,
  edit: PenTool,
  message: MessageSquare,
  chat: MessageSquare,
  star: Star,
  trophy: Trophy,
  award: Award,
  shield: Shield,
  flame: Flame,
  sparkles: Sparkles,
  heart: Heart,
  crown: Crown,
};

/** 徽章图标渲染：优先识别 Emoji，其次映射 Lucide 图标 key，未知 key 回退默认 Award。 */
export function BadgeIcon({
  icon,
  className,
}: {
  icon?: string | null;
  className?: string;
}) {
  const trimmed = icon?.trim() ?? '';
  if (!trimmed) {
    return <Award className={cn('h-6 w-6', className)} aria-hidden="true" />;
  }

  const key = trimmed.toLowerCase();
  const MappedIcon = ICON_MAP[key];
  if (MappedIcon) {
    return (
      <MappedIcon className={cn('h-6 w-6', className)} aria-hidden="true" />
    );
  }

  // 若为纯 ASCII 标识符但未匹配已知 Lucide 键，优雅回退 Award
  if (/^[a-z0-9_-]+$/i.test(trimmed)) {
    return <Award className={cn('h-6 w-6', className)} aria-hidden="true" />;
  }

  // Emoji 或符号字符直接渲染
  return (
    <span className="text-2xl leading-none select-none" aria-hidden="true">
      {trimmed}
    </span>
  );
}

/** 徽章网格：优先展示已获得徽章，未获得徽章灰态弱化展示。 */
export function BadgeGrid({ badges }: { badges: BadgeView[] }) {
  const ordered = [
    ...badges.filter((b) => b.earned),
    ...badges.filter((b) => !b.earned),
  ];

  return (
    <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-3">
      {ordered.map((badge) => (
        <div
          key={badge.code}
          className={cn(
            'flex items-start gap-3.5 rounded-xl border p-4 transition',
            badge.earned
              ? 'border-amber-200 bg-gradient-to-br from-amber-50/70 to-white dark:border-amber-900/50 dark:from-amber-950/25 dark:to-slate-900'
              : 'border-slate-200 bg-slate-50/70 opacity-75 dark:border-slate-800 dark:bg-slate-900/50',
          )}
        >
          <div
            className={cn(
              'flex h-12 w-12 shrink-0 items-center justify-center rounded-xl',
              badge.earned
                ? 'bg-amber-100 text-amber-600 dark:bg-amber-950/60 dark:text-amber-300'
                : 'bg-slate-200/80 text-slate-400 grayscale dark:bg-slate-800 dark:text-slate-500',
            )}
          >
            <BadgeIcon icon={badge.icon} />
          </div>

          <div className="min-w-0 flex-1">
            <div className="flex items-center gap-2">
              <h3 className="truncate text-sm font-semibold text-slate-900 dark:text-slate-100">
                {badge.name}
              </h3>
              {badge.earned ? (
                <span className="shrink-0 rounded-full bg-amber-100 px-2 py-0.5 text-[11px] font-medium text-amber-700 dark:bg-amber-950/60 dark:text-amber-300">
                  已获得
                </span>
              ) : (
                <span className="inline-flex shrink-0 items-center gap-0.5 rounded-full bg-slate-200/80 px-2 py-0.5 text-[11px] text-slate-500 dark:bg-slate-800 dark:text-slate-400">
                  <Lock className="h-2.5 w-2.5" />
                  未解锁
                </span>
              )}
            </div>

            <p className="mt-1 text-xs leading-relaxed text-slate-600 dark:text-slate-400">
              {badge.description}
            </p>

            {badge.earned && badge.earnedAt && (
              <p className="mt-2 text-[11px] text-amber-700/80 dark:text-amber-400/80">
                获得于 {formatDate(badge.earnedAt)}
              </p>
            )}
          </div>
        </div>
      ))}
    </div>
  );
}
