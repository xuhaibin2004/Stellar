import { ChevronLeft, ChevronRight } from 'lucide-react';
import { cn } from '@/utils/cn';

/** 通用分页器。page 从 1 开始。 */
export function Pagination({
  page,
  pageSize,
  total,
  onChange,
  className,
}: {
  page: number;
  pageSize: number;
  total: number;
  onChange: (nextPage: number) => void;
  className?: string;
}) {
  const totalPages = Math.max(1, Math.ceil(total / pageSize));
  if (totalPages <= 1) return null;

  // 生成页码：首页、末页、当前页附近各 1 页，其余省略
  const pages: (number | 'ellipsis')[] = [];
  const push = (value: number | 'ellipsis') => {
    if (value === 'ellipsis') {
      if (pages[pages.length - 1] !== 'ellipsis') pages.push('ellipsis');
      return;
    }
    if (value >= 1 && value <= totalPages && !pages.includes(value)) {
      pages.push(value);
    }
  };

  push(1);
  push(page - 1);
  push(page);
  push(page + 1);
  push(totalPages);
  pages.sort((a, b) => {
    if (a === 'ellipsis') return 1;
    if (b === 'ellipsis') return -1;
    return a - b;
  });

  // 重新整理：省略号只应出现在间隔处
  const normalized: (number | 'ellipsis')[] = [];
  let previous = 0;
  for (const value of pages) {
    if (value === 'ellipsis') {
      if (previous !== 0 && previous < totalPages) normalized.push('ellipsis');
      continue;
    }
    if (previous && value - previous > 1) normalized.push('ellipsis');
    normalized.push(value);
    previous = value;
  }

  const buttonClass =
    'inline-flex h-8 min-w-8 items-center justify-center rounded-lg border border-slate-200 px-2 text-sm font-medium text-slate-600 transition hover:bg-slate-50 disabled:cursor-not-allowed disabled:opacity-40 dark:border-slate-700 dark:text-slate-300 dark:hover:bg-slate-800';

  return (
    <nav
      className={cn('flex items-center justify-center gap-1.5', className)}
      aria-label="分页"
    >
      <button
        type="button"
        onClick={() => onChange(page - 1)}
        disabled={page <= 1}
        aria-label="上一页"
        className={buttonClass}
      >
        <ChevronLeft className="h-4 w-4" />
      </button>

      {normalized.map((value, index) =>
        value === 'ellipsis' ? (
          <span
            key={`e-${index}`}
            className="px-1 text-sm text-slate-400"
            aria-hidden="true"
          >
            …
          </span>
        ) : (
          <button
            key={value}
            type="button"
            onClick={() => onChange(value)}
            aria-current={value === page ? 'page' : undefined}
            className={cn(
              buttonClass,
              value === page &&
                'border-brand-600 bg-brand-600 text-white hover:bg-brand-700 dark:border-brand-500 dark:bg-brand-600',
            )}
          >
            {value}
          </button>
        ),
      )}

      <button
        type="button"
        onClick={() => onChange(page + 1)}
        disabled={page >= totalPages}
        aria-label="下一页"
        className={buttonClass}
      >
        <ChevronRight className="h-4 w-4" />
      </button>
    </nav>
  );
}
