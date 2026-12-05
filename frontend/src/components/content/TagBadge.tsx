import { Link } from 'react-router-dom';
import { cn } from '@/utils/cn';

/** 标签徽章：点击跳标签详情。 */
export function TagBadge({
  id,
  name,
  className,
  asLink = true,
}: {
  id: string;
  name: string;
  className?: string;
  asLink?: boolean;
}) {
  const classes = cn(
    'inline-flex items-center rounded-full bg-slate-100 px-2.5 py-0.5 text-xs font-medium text-slate-600 transition hover:bg-brand-50 hover:text-brand-700 dark:bg-slate-800 dark:text-slate-300 dark:hover:bg-brand-950/60 dark:hover:text-brand-300',
    className,
  );

  if (!asLink) {
    return <span className={classes}>{name}</span>;
  }

  return (
    <Link to={`/tags/${id}`} className={classes}>
      {name}
    </Link>
  );
}
