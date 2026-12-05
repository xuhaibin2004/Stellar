import { Navigate, Outlet, useLocation } from 'react-router-dom';
import { useAuthStore } from '@/stores/authStore';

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
