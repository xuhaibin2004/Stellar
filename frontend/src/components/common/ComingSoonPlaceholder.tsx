import { Link } from 'react-router-dom';
import { Construction } from 'lucide-react';

/**
 * Phase 2/3/4 落地页占位组件。
 *
 * 目的：后端邮件 / 通知里的链接已经写死这些路径，Phase 1 必须注册干净占位页，
 * 避免用户点击后白屏或 404；但不在 Phase 1 越界实现后续阶段的业务逻辑。
 */
export function ComingSoonPlaceholder({
  title,
  phase,
  description,
}: {
  title: string;
  /** 计划实现阶段，如「Phase 2」 */
  phase: string;
  description?: string;
}) {
  return (
    <div className="mx-auto flex max-w-lg flex-col items-center justify-center px-6 py-20 text-center">
      <div className="mb-4 rounded-full bg-brand-50 p-4 text-brand-600 dark:bg-brand-950/50 dark:text-brand-400">
        <Construction className="h-8 w-8" />
      </div>
      <h1 className="text-xl font-semibold text-slate-900 dark:text-slate-100">
        {title}
      </h1>
      <p className="mt-2 text-sm text-slate-500 dark:text-slate-400">
        {description ?? '该功能正在建设中，将在后续版本开放。'}
      </p>
      <span className="mt-3 rounded-full bg-slate-100 px-3 py-1 text-xs font-medium text-slate-600 dark:bg-slate-800 dark:text-slate-300">
        计划于 {phase} 上线
      </span>
      <Link
        to="/"
        className="mt-6 rounded-lg bg-brand-600 px-4 py-2 text-sm font-medium text-white transition hover:bg-brand-700"
      >
        返回首页
      </Link>
    </div>
  );
}
