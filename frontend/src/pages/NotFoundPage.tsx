import { Link } from 'react-router-dom';
import { Compass } from 'lucide-react';

/** 404 页面：访问不存在资源时优雅降级。 */
export function NotFoundPage() {
  return (
    <div className="mx-auto flex max-w-md flex-col items-center justify-center px-6 py-24 text-center">
      <div className="mb-4 rounded-full bg-slate-100 p-4 text-slate-400 dark:bg-slate-800">
        <Compass className="h-8 w-8" />
      </div>
      <h1 className="text-4xl font-bold text-slate-900 dark:text-slate-100">
        404
      </h1>
      <p className="mt-2 text-base font-medium text-slate-700 dark:text-slate-300">
        页面不存在或已被删除
      </p>
      <p className="mt-1.5 text-sm text-slate-500 dark:text-slate-400">
        你访问的内容可能已被移除，或者链接有误。
      </p>
      <Link
        to="/"
        className="mt-6 rounded-lg bg-brand-600 px-5 py-2 text-sm font-medium text-white transition hover:bg-brand-700"
      >
        返回首页
      </Link>
    </div>
  );
}
