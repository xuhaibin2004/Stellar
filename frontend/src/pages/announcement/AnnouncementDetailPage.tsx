import { useEffect, useRef } from 'react';
import { Link, useParams } from 'react-router-dom';
import { useMutation, useQuery } from '@tanstack/react-query';
import { AlertTriangle, Info, Pin } from 'lucide-react';
import { getAnnouncement, markAnnouncementRead } from '@/api/announcement';
import { MarkdownViewer } from '@/components/markdown/MarkdownViewer';
import { DetailSkeleton, ErrorState } from '@/components/common/LoadingSkeleton';
import { useAuthStore } from '@/stores/authStore';
import { formatDateTime } from '@/utils/format';
import { cn } from '@/utils/cn';

/** 公告详情页：/announcements/:id（登录访问时自动标记已读）。 */
export function AnnouncementDetailPage() {
  const { id = '' } = useParams();
  const isLoggedIn = Boolean(useAuthStore((state) => state.accessToken));
  const markedRef = useRef(false);

  const detail = useQuery({
    queryKey: ['announcement', id],
    queryFn: () => getAnnouncement(id),
    enabled: Boolean(id),
  });

  const markRead = useMutation({
    mutationFn: () => markAnnouncementRead(id),
  });

  // 登录用户访问时自动标记已读（StrictMode 守卫，只发一次）
  useEffect(() => {
    if (!isLoggedIn || !id || markedRef.current) return;
    if (detail.data?.isRead === true) return;
    markedRef.current = true;
    markRead.mutate();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [isLoggedIn, id, detail.data]);

  if (detail.isLoading) return <DetailSkeleton />;
  if (detail.isError || !detail.data) {
    return (
      <ErrorState
        message={
          detail.error instanceof Error ? detail.error.message : '公告不存在'
        }
        onRetry={() => void detail.refetch()}
      />
    );
  }

  const item = detail.data;
  const isImportant = item.level === 'IMPORTANT';

  return (
    <div className="mx-auto max-w-3xl">
      <Link
        to="/announcements"
        className="mb-4 inline-block text-sm text-slate-500 hover:text-brand-600 dark:text-slate-400"
      >
        ← 返回公告列表
      </Link>

      <article className="rounded-xl border border-slate-200 bg-white p-6 dark:border-slate-800 dark:bg-slate-900">
        <div className="mb-3 flex flex-wrap items-center gap-2">
          <span
            className={cn(
              'inline-flex items-center gap-1 rounded-full px-2.5 py-0.5 text-xs font-medium',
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
          <time dateTime={item.publishedAt} className="text-xs text-slate-400">
            发布于 {formatDateTime(item.publishedAt)}
          </time>
        </div>

        <h1 className="text-2xl font-bold leading-snug text-slate-900 dark:text-slate-100">
          {item.title}
        </h1>

        {item.summary && (
          <p className="mt-3 rounded-lg bg-slate-50 p-3 text-sm text-slate-600 dark:bg-slate-800/60 dark:text-slate-300">
            {item.summary}
          </p>
        )}

        <div className="mt-6 border-t border-slate-100 pt-6 dark:border-slate-800">
          <MarkdownViewer content={item.contentMarkdown} />
        </div>
      </article>
    </div>
  );
}
