import { Link } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { AlertTriangle, Info, Pin } from 'lucide-react';
import { listLatestAnnouncements } from '@/api/announcement';
import { cn } from '@/utils/cn';
import { formatDate } from '@/utils/format';

/**
 * 首页顶部公告条：展示最新 3 条公告。
 * 依据 level（NORMAL / IMPORTANT）区分语义色，置顶公告带图钉标记。
 */
export function AnnouncementBanner() {
  const { data } = useQuery({
    queryKey: ['announcements-latest'],
    queryFn: () => listLatestAnnouncements(3),
    staleTime: 60_000,
  });

  if (!data || data.length === 0) return null;

  return (
    <div className="border-b border-slate-200 bg-white dark:border-slate-800 dark:bg-slate-900">
      <div className="mx-auto max-w-6xl divide-y divide-slate-100 px-4 dark:divide-slate-800">
        {data.map((item) => {
          const isImportant = item.level === 'IMPORTANT';
          return (
            <Link
              key={item.id}
              to={`/announcements/${item.id}`}
              className={cn(
                'flex items-center gap-2 py-2 text-sm transition hover:bg-slate-50 dark:hover:bg-slate-800/50',
                isImportant
                  ? 'text-amber-700 dark:text-amber-300'
                  : 'text-slate-600 dark:text-slate-300',
              )}
            >
              {isImportant ? (
                <AlertTriangle className="h-4 w-4 shrink-0" />
              ) : (
                <Info className="h-4 w-4 shrink-0 text-slate-400" />
              )}
              {item.isPinned && (
                <Pin
                  className="h-3.5 w-3.5 shrink-0 text-brand-600 dark:text-brand-400"
                  aria-label="置顶"
                />
              )}
              <span className="min-w-0 flex-1 truncate">{item.title}</span>
              <time
                dateTime={item.publishedAt}
                className="shrink-0 text-xs text-slate-400"
              >
                {formatDate(item.publishedAt)}
              </time>
            </Link>
          );
        })}
      </div>
    </div>
  );
}
