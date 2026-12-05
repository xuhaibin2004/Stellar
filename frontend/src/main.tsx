import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { RouterProvider } from 'react-router-dom';
import { Toaster, toast } from 'sonner';
import { router } from './router';
import { configureClient } from './api/client';
import { ApiError, ErrorCode } from './types/api';
import { useAuthStore } from './stores/authStore';
import { applyTheme, useThemeStore } from './stores/themeStore';
import './index.css';

/**
 * QueryClient：认证类错误不重试（重试无意义且会放大 401）。
 */
const queryClient = new QueryClient({
  defaultOptions: {
    queries: {
      staleTime: 30_000,
      gcTime: 5 * 60_000,
      refetchOnWindowFocus: false,
      retry: (failureCount, error) => {
        if (error instanceof ApiError) {
          // 4xx 一律不重试
          if (error.httpStatus >= 400 && error.httpStatus < 500) return false;
        }
        return failureCount < 2;
      },
    },
    mutations: { retry: false },
  },
});

/**
 * 全局错误提示策略：按错误码差异化处理。
 * 表单字段级错误（10001）交由表单组件 setError 处理，此处不 Toast 避免重复。
 */
configureClient({
  onError: (error) => {
    // 字段级校验错误由表单自行标红，不做全局 Toast
    if (error.code === ErrorCode.VALIDATION_FAILED && error.fieldErrors) return;
    // 登录态失效由 onSessionExpired 统一处理
    if (error.code === ErrorCode.UNAUTHORIZED) return;
    toast.error(error.message);
  },
  onSessionExpired: () => {
    useAuthStore.getState().clear();
    toast.error('登录已过期，请重新登录');
    const current = window.location.pathname + window.location.search;
    const redirect = encodeURIComponent(current);
    window.location.assign(`/login?redirect=${redirect}`);
  },
});

// 首次挂载前应用主题，避免闪白
applyTheme(useThemeStore.getState().mode);

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <QueryClientProvider client={queryClient}>
      <RouterProvider router={router} />
      <Toaster position="top-center" richColors closeButton />
    </QueryClientProvider>
  </StrictMode>,
);
