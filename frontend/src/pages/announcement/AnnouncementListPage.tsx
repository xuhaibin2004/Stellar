import { useState } from 'react';
import { Link } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { AlertTriangle, Info, Megaphone, Pin } from 'lucide-react';
import { listAnnouncements } from '@/api/announcement';
import { ListSkeleton } from '@/components/common/LoadingSkeleton';
import { EmptyState } from '@/components/common/EmptyState';
import { Pagination } from '@/components/content/Pagination';
import { formatDateTime } from '@/utils/format';
import { cn } from '@/utils/cn';

/** 公告列表页：/announcements */
export function AnnouncementListPage() {
  const [page, setPage] = useState(1);

  const { data, isLoading } = useQuery({
    queryKey: ['announcements', page],
    queryFn: () => listAnnouncements(page, 10),
    staleTime: 60_000,
  });

  return (
    <div className="mx-auto max-w-3xl">
      <h1 className="mb-4 text-xl font-semibold text-slate-900 dark:text-slate-100">
        公告
      </h1>

      {isLoading ? (
        <ListSkeleton rows={4} />
      ) : !data || data.list.length === 0 ? (
        <EmptyState
          icon={<Megaphone className="h-8 w-8" />}
          title="还没有公告"
        />
      ) : (
        <div className="space-y-3">
          {data.list.map((item) => {
            const isImportant = item.level === 'IMPORTANT';
            return (
              <Link
                key={item.id}
                to={`/announcements/${item.id}`}
                className="block rounded-xl border border-slate-200 bg-white p-4 transition hover:border-slate-300 dark:border-slate-800 dark:bg-slate-900 dark:hover:border-slate-700"
              >
                <div className="mb-2 flex flex-wrap items-center gap-2">
                  <span
                    className={cn(
                      'inline-flex items-center gap-1 rounded-full px-2 py-0.5 text-xs font-medium',
                      isImportant
                        ? 'bg-amber-50 text-amber-700 dark:bg-amber-950/50 dark:text-amber-300'
                        : 'bg-slate-100 text-slate-600 dark:bg-slate-800 dark:text-slate-300',
                    )}
                  >
                    {isImportant ? (
                      <AlertTriangle className="h-3 w-3" />
                    ) : (
                      <Info className="h-3 w-3" />
                    )}
                    {isImportant ? '重要' : '普通'}
                  </span>
                  {item.isPinned && (
                    <span className="inline-flex items-center gap-1 rounded-full bg-brand-50 px-2 py-0.5 text-xs font-medium text-brand-700 dark:bg-brand-950/60 dark:text-brand-300">
                      <Pin className="h-3 w-3" />
                      置顶
                    </span>
                  )}
                  {item.isRead === false && (
                    <span className="rounded-full bg-rose-50 px-2 py-0.5 text-xs font-medium text-rose-600 dark:bg-rose-950/50 dark:text-rose-400">
                      未读
                    </span>
                  )}
                  <time
                    dateTime={item.publishedAt}
                    className="ml-auto text-xs text-slate-400"
                  >
                    {formatDateTime(item.publishedAt)}
                  </time>
                </div>

                <h2 className="text-base font-semibold text-slate-900 dark:text-slate-100">
                  {item.title}
                </h2>
                {item.summary && (
                  <p className="mt-1.5 line-clamp-2 text-sm text-slate-600 dark:text-slate-400">
                    {item.summary}
                  </p>
                )}
              </Link>
            );
          })}

          <Pagination
            page={data.page}
            pageSize={data.pageSize}
            total={data.total}
            onChange={setPage}
            className="pt-4"
          />
        </div>
      )}
    </div>
  );
}
