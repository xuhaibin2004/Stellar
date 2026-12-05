import type { ReactNode } from 'react';
import { cn } from '@/utils/cn';

/** 骨架屏块。 */
export function Skeleton({ className }: { className?: string }) {
  return (
    <div
      className={cn(
        'animate-pulse rounded-md bg-slate-200/70 dark:bg-slate-700/50',
        className,
      )}
      aria-hidden="true"
    />
  );
}

/** 列表加载骨架屏：用于帖子 / 问题列表占位。 */
export function ListSkeleton({ rows = 5 }: { rows?: number }) {
  return (
    <div className="space-y-3" role="status" aria-label="加载中">
      {Array.from({ length: rows }).map((_, index) => (
        <div
          key={index}
          className="rounded-xl border border-slate-200 bg-white p-4 dark:border-slate-800 dark:bg-slate-900"
        >
          <Skeleton className="h-5 w-3/5" />
          <Skeleton className="mt-3 h-4 w-full" />
          <Skeleton className="mt-2 h-4 w-4/5" />
          <div className="mt-4 flex gap-3">
            <Skeleton className="h-6 w-16 rounded-full" />
            <Skeleton className="h-6 w-16 rounded-full" />
            <Skeleton className="ml-auto h-6 w-24" />
          </div>
        </div>
      ))}
    </div>
  );
}

/** 详情页加载骨架屏。 */
export function DetailSkeleton() {
  return (
    <div className="space-y-4" role="status" aria-label="加载中">
      <Skeleton className="h-8 w-2/3" />
      <div className="flex gap-3">
        <Skeleton className="h-9 w-9 rounded-full" />
        <Skeleton className="h-4 w-40 self-center" />
      </div>
      <Skeleton className="h-4 w-full" />
      <Skeleton className="h-4 w-full" />
      <Skeleton className="h-4 w-5/6" />
      <Skeleton className="h-40 w-full" />
    </div>
  );
}

/** 加载态容器：统一处理 loading / error / empty。 */
export function AsyncBoundary({
  loading,
  error,
  empty,
  children,
  loadingFallback,
}: {
  loading: boolean;
  error?: unknown;
  empty?: boolean;
  children: ReactNode;
  loadingFallback?: ReactNode;
}) {
  if (loading) return <>{loadingFallback ?? <ListSkeleton />}</>;
  if (error) {
    const message = error instanceof Error ? error.message : '加载失败';
    return <ErrorState message={message} />;
  }
  if (empty) return null;
  return <>{children}</>;
}

/** 错误态。 */
export function ErrorState({
  message,
  onRetry,
}: {
  message: string;
  onRetry?: () => void;
}) {
  return (
    <div className="rounded-xl border border-rose-200 bg-rose-50/60 p-6 text-center dark:border-rose-900/50 dark:bg-rose-950/30">
      <p className="text-sm text-rose-700 dark:text-rose-300">{message}</p>
      {onRetry && (
        <button
          type="button"
          onClick={onRetry}
          className="mt-3 rounded-lg bg-rose-600 px-4 py-1.5 text-sm font-medium text-white hover:bg-rose-700"
        >
          重试
        </button>
      )}
    </div>
  );
}
