import { Outlet, useLocation } from 'react-router-dom';
import { useEffect } from 'react';
import { Header } from './Header';
import { AnnouncementBanner } from './AnnouncementBanner';
import { AnnouncementPopupModal } from './AnnouncementPopupModal';
import { useRealtimeStream } from '@/realtime/useRealtimeStream';

/** 路由切换时回到顶部。 */
function ScrollToTop() {
  const { pathname } = useLocation();
  useEffect(() => {
    // 有锚点时交给页面自行滚动定位，不强行回顶
    if (window.location.hash) return;
    window.scrollTo({ top: 0, behavior: 'instant' as ScrollBehavior });
  }, [pathname]);
  return null;
}

/** 全局布局：顶栏 + 公告条 + 内容区 + 强制弹窗 + 页脚 + 全局 SSE。 */
export function AppLayout() {
  useRealtimeStream();

  return (
    <div className="flex min-h-full flex-col">
      <ScrollToTop />
      <Header />
      <AnnouncementBanner />
      <main className="mx-auto w-full max-w-6xl flex-1 px-4 py-6">
        <Outlet />
      </main>
      <footer className="border-t border-slate-200 bg-white py-6 text-center text-xs text-slate-400 dark:border-slate-800 dark:bg-slate-900">
        New Stellar · 繁星阁 — 中文技术与知识社区
      </footer>
      <AnnouncementPopupModal />
    </div>
  );
}
