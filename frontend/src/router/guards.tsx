import { Link, Navigate, Outlet, useLocation } from 'react-router-dom';
import { ShieldAlert } from 'lucide-react';
import { useAuthStore } from '@/stores/authStore';
import type { UserRole } from '@/types/auth';

/**
 * 登录守卫：未登录跳转 /login?redirect=<当前路径>。
 */
export function AuthGuard() {
  const accessToken = useAuthStore((state) => state.accessToken);
  const location = useLocation();

  if (!accessToken) {
    const redirect = encodeURIComponent(
      `${location.pathname}${location.search}`,
    );
    return <Navigate to={`/login?redirect=${redirect}`} replace />;
  }

  return <Outlet />;
}

/**
 * 游客守卫：已登录用户访问登录 / 注册页时重定向到首页。
 */
export function GuestGuard() {
  const accessToken = useAuthStore((state) => state.accessToken);
  const location = useLocation();

  if (accessToken) {
    const params = new URLSearchParams(location.search);
    const redirect = params.get('redirect');
    // 仅允许站内相对路径，防止开放重定向
    const target =
      redirect && redirect.startsWith('/') && !redirect.startsWith('//')
        ? redirect
        : '/';
    return <Navigate to={target} replace />;
  }

  return <Outlet />;
}

/**
 * 角色守卫：按允许的角色放行，未登录跳登录，角色不符展示 403 无权访问页。
 */
export function RoleGuard({ roles }: { roles: UserRole[] }) {
  const accessToken = useAuthStore((state) => state.accessToken);
  const user = useAuthStore((state) => state.user);
  const location = useLocation();

  if (!accessToken) {
    const redirect = encodeURIComponent(
      `${location.pathname}${location.search}`,
    );
    return <Navigate to={`/login?redirect=${redirect}`} replace />;
  }

  if (!user || !roles.includes(user.role)) {
    return (
      <div className="mx-auto flex min-h-[60vh] max-w-md flex-col items-center justify-center px-6 py-16 text-center">
        <div className="mb-4 rounded-full bg-rose-50 p-4 text-rose-600 dark:bg-rose-950/50 dark:text-rose-400">
          <ShieldAlert className="h-8 w-8" />
        </div>
        <span className="rounded-full bg-rose-100 px-2.5 py-0.5 text-xs font-semibold text-rose-700 dark:bg-rose-950 dark:text-rose-300">
          403 Forbidden
        </span>
        <h1 className="mt-3 text-xl font-semibold text-slate-900 dark:text-slate-100">
          无权访问该管理页面
        </h1>
        <p className="mt-2 text-sm text-slate-500 dark:text-slate-400">
          当前账号角色无法访问此功能区域，如需调整权限请联系系统管理员。
        </p>
        <div className="mt-6 flex flex-wrap items-center justify-center gap-3">
          {user?.role === 'MODERATOR' && (
            <Link
              to="/admin/reviews"
              className="rounded-lg bg-brand-600 px-4 py-2 text-sm font-medium text-white transition hover:bg-brand-700"
            >
              返回审核队列
            </Link>
          )}
          <Link
            to="/"
            className="rounded-lg border border-slate-300 bg-white px-4 py-2 text-sm font-medium text-slate-700 transition hover:bg-slate-50 dark:border-slate-700 dark:bg-slate-900 dark:text-slate-200 dark:hover:bg-slate-800"
          >
            返回首页
          </Link>
        </div>
      </div>
    );
  }

  return <Outlet />;
}

/** /admin 入口自动按角色落盘：ADMIN 进统计看板，MODERATOR 进审核队列。 */
export function AdminIndexRedirect() {
  const user = useAuthStore((state) => state.user);
  if (user?.role === 'ADMIN') {
    return <Navigate to="/admin/statistics" replace />;
  }
  return <Navigate to="/admin/reviews" replace />;
}
