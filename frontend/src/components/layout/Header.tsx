import { Link, NavLink, useNavigate } from 'react-router-dom';
import { useEffect, useRef, useState } from 'react';
import {
  Award,
  Bell,
  Bookmark,
  ChevronDown,
  FileText,
  Flag,
  LogOut,
  Mail,
  Menu,
  Moon,
  PenSquare,
  Scale,
  Settings,
  Shield,
  ShieldBan,
  ShieldCheck,
  Sparkles,
  Sun,
  Trophy,
  User as UserIcon,
  X,
} from 'lucide-react';
import { useAuthStore } from '@/stores/authStore';
import { useRealtimeStore } from '@/stores/realtimeStore';
import { useThemeStore, type ThemeMode } from '@/stores/themeStore';
import { logout as logoutApi } from '@/api/auth';
import { resolveAssetUrl } from '@/utils/asset';
import { SearchBarWithSuggest } from './SearchBarWithSuggest';
import { NotificationBell } from '@/components/notification/NotificationBell';
import { MessageIconBadge } from '@/components/message/MessageIconBadge';
import { cn } from '@/utils/cn';
import { toast } from 'sonner';

const THEME_CYCLE: ThemeMode[] = ['light', 'dark', 'system'];
const THEME_LABEL: Record<ThemeMode, string> = {
  light: '明亮',
  dark: '暗色',
  system: '跟随系统',
};

/** 站点顶栏：品牌、导航、全局搜索、主题切换、用户菜单。 */
export function Header() {
  const navigate = useNavigate();
  const { user, accessToken, refreshToken, clear } = useAuthStore();
  const { mode, setMode } = useThemeStore();
  const [mobileMenuOpen, setMobileMenuOpen] = useState(false);
  const [userMenuOpen, setUserMenuOpen] = useState(false);
  const userMenuRef = useRef<HTMLDivElement | null>(null);

  const isLoggedIn = Boolean(accessToken);
  const canAccessAdmin = Boolean(
    user && (user.role === 'MODERATOR' || user.role === 'ADMIN'),
  );

  useEffect(() => {
    if (!userMenuOpen) return;
    const handleClickOutside = (e: MouseEvent) => {
      if (
        userMenuRef.current &&
        !userMenuRef.current.contains(e.target as Node)
      ) {
        setUserMenuOpen(false);
      }
    };
    const handleKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') setUserMenuOpen(false);
    };
    document.addEventListener('mousedown', handleClickOutside);
    window.addEventListener('keydown', handleKey);
    return () => {
      document.removeEventListener('mousedown', handleClickOutside);
      window.removeEventListener('keydown', handleKey);
    };
  }, [userMenuOpen]);

  const handleLogout = async () => {
    try {
      if (refreshToken) await logoutApi(refreshToken);
    } catch {
      // 登出失败也要清本地态，避免卡在「已登录但服务端会话已失效」
    } finally {
      clear();
      useRealtimeStore.getState().reset();
      toast.success('已退出登录');
      navigate('/');
    }
  };

  const cycleTheme = () => {
    const next = THEME_CYCLE[(THEME_CYCLE.indexOf(mode) + 1) % THEME_CYCLE.length];
    setMode(next);
    toast.success(`主题：${THEME_LABEL[next]}`);
  };

  const navLinkClass = ({ isActive }: { isActive: boolean }) =>
    cn(
      'rounded-lg px-3 py-1.5 text-sm font-medium transition',
      isActive
        ? 'bg-brand-50 text-brand-700 dark:bg-brand-950/60 dark:text-brand-300'
        : 'text-slate-600 hover:bg-slate-100 hover:text-slate-900 dark:text-slate-300 dark:hover:bg-slate-800',
    );

  return (
    <header className="sticky top-0 z-40 border-b border-slate-200 bg-white/85 backdrop-blur-md dark:border-slate-800 dark:bg-slate-900/85">
      <div className="mx-auto flex h-14 max-w-6xl items-center gap-3 px-4">
        {/* 品牌 */}
        <Link
          to="/"
          className="flex shrink-0 items-center gap-1.5 font-semibold text-slate-900 dark:text-slate-100"
        >
          <Sparkles className="h-5 w-5 text-brand-600 dark:text-brand-400" />
          <span className="hidden sm:inline">繁星阁</span>
        </Link>

        {/* 桌面导航 */}
        <nav className="hidden items-center gap-1 md:flex">
          <NavLink to="/" end className={navLinkClass}>
            首页
          </NavLink>
          <NavLink to="/questions" className={navLinkClass}>
            问答
          </NavLink>
          <NavLink to="/tags" className={navLinkClass}>
            标签
          </NavLink>
          <NavLink to="/leaderboard" className={navLinkClass}>
            排行榜
          </NavLink>
          <NavLink to="/badges" className={navLinkClass}>
            徽章
          </NavLink>
          <NavLink to="/announcements" className={navLinkClass}>
            公告
          </NavLink>
        </nav>

        {/* 搜索 */}
        <div className="mx-auto w-full max-w-md">
          <SearchBarWithSuggest />
        </div>

        {/* 右侧操作 */}
        <div className="flex shrink-0 items-center gap-1">
          <button
            type="button"
            onClick={cycleTheme}
            aria-label={`切换主题（当前：${THEME_LABEL[mode]}）`}
            title={`主题：${THEME_LABEL[mode]}`}
            className="rounded-lg p-2 text-slate-500 hover:bg-slate-100 hover:text-slate-800 dark:text-slate-400 dark:hover:bg-slate-800 dark:hover:text-slate-200"
          >
            {mode === 'dark' ? (
              <Moon className="h-4 w-4" />
            ) : (
              <Sun className="h-4 w-4" />
            )}
          </button>

          {isLoggedIn && user ? (
            <>
              <Link
                to="/posts/new"
                className="hidden items-center gap-1.5 rounded-lg bg-brand-600 px-3 py-1.5 text-sm font-medium text-white transition hover:bg-brand-700 sm:inline-flex"
              >
                <PenSquare className="h-4 w-4" />
                发帖
              </Link>
              <NotificationBell />
              <MessageIconBadge />
              <Link
                to="/me/content"
                aria-label="我的收藏与创作"
                title="我的创作"
                className="hidden rounded-lg p-2 text-slate-500 hover:bg-slate-100 hover:text-slate-800 sm:inline-flex dark:text-slate-400 dark:hover:bg-slate-800"
              >
                <Bookmark className="h-4 w-4" />
              </Link>
              <div className="relative flex items-center" ref={userMenuRef}>
                <Link
                  to={`/users/${user.id}`}
                  className="flex items-center gap-2 rounded-lg p-1 hover:bg-slate-100 dark:hover:bg-slate-800"
                  title={user.nickname}
                >
                  {user.avatarUrl ? (
                    <img
                      src={resolveAssetUrl(user.avatarUrl) ?? undefined}
                      alt={user.nickname}
                      className="h-7 w-7 rounded-full object-cover"
                    />
                  ) : (
                    <span className="flex h-7 w-7 items-center justify-center rounded-full bg-brand-100 text-xs font-semibold text-brand-700 dark:bg-brand-950 dark:text-brand-300">
                      {user.nickname.slice(0, 1)}
                    </span>
                  )}
                </Link>
                <button
                  type="button"
                  onClick={() => setUserMenuOpen((prev) => !prev)}
                  aria-label="用户菜单"
                  aria-expanded={userMenuOpen}
                  className="hidden rounded-lg p-1 text-slate-400 hover:bg-slate-100 hover:text-slate-700 sm:inline-flex dark:hover:bg-slate-800 dark:hover:text-slate-200"
                >
                  <ChevronDown className="h-3.5 w-3.5" />
                </button>
                {userMenuOpen && (
                  <div className="absolute top-full right-0 z-30 mt-1.5 w-48 overflow-hidden rounded-xl border border-slate-200 bg-white py-1 shadow-lg dark:border-slate-700 dark:bg-slate-900">
                    {canAccessAdmin && (
                      <>
                        <Link
                          to="/admin"
                          onClick={() => setUserMenuOpen(false)}
                          className="flex items-center gap-2 bg-brand-50/70 px-3 py-2 text-sm font-medium text-brand-700 hover:bg-brand-100/70 dark:bg-brand-950/40 dark:text-brand-300 dark:hover:bg-brand-950/70"
                        >
                          <ShieldCheck className="h-4 w-4" />
                          治理后台
                        </Link>
                        <div className="my-1 border-t border-slate-100 dark:border-slate-800" />
                      </>
                    )}
                    <Link
                      to={`/users/${user.id}`}
                      onClick={() => setUserMenuOpen(false)}
                      className="flex items-center gap-2 px-3 py-2 text-sm text-slate-700 hover:bg-slate-50 dark:text-slate-200 dark:hover:bg-slate-800"
                    >
                      <UserIcon className="h-4 w-4 text-slate-400" />
                      个人主页
                    </Link>
                    <Link
                      to="/notifications/digests"
                      onClick={() => setUserMenuOpen(false)}
                      className="flex items-center gap-2 px-3 py-2 text-sm text-slate-700 hover:bg-slate-50 dark:text-slate-200 dark:hover:bg-slate-800"
                    >
                      <FileText className="h-4 w-4 text-slate-400" />
                      通知摘要
                    </Link>
                    <Link
                      to="/settings/profile"
                      onClick={() => setUserMenuOpen(false)}
                      className="flex items-center gap-2 px-3 py-2 text-sm text-slate-700 hover:bg-slate-50 dark:text-slate-200 dark:hover:bg-slate-800"
                    >
                      <Settings className="h-4 w-4 text-slate-400" />
                      资料设置
                    </Link>
                    <Link
                      to="/settings/account"
                      onClick={() => setUserMenuOpen(false)}
                      className="flex items-center gap-2 px-3 py-2 text-sm text-slate-700 hover:bg-slate-50 dark:text-slate-200 dark:hover:bg-slate-800"
                    >
                      <Shield className="h-4 w-4 text-slate-400" />
                      账号安全
                    </Link>
                    <Link
                      to="/settings/notifications"
                      onClick={() => setUserMenuOpen(false)}
                      className="flex items-center gap-2 px-3 py-2 text-sm text-slate-700 hover:bg-slate-50 dark:text-slate-200 dark:hover:bg-slate-800"
                    >
                      <Bell className="h-4 w-4 text-slate-400" />
                      通知偏好
                    </Link>
                    <Link
                      to="/settings/email"
                      onClick={() => setUserMenuOpen(false)}
                      className="flex items-center gap-2 px-3 py-2 text-sm text-slate-700 hover:bg-slate-50 dark:text-slate-200 dark:hover:bg-slate-800"
                    >
                      <Mail className="h-4 w-4 text-slate-400" />
                      邮件偏好
                    </Link>
                    <Link
                      to="/settings/blocks"
                      onClick={() => setUserMenuOpen(false)}
                      className="flex items-center gap-2 px-3 py-2 text-sm text-slate-700 hover:bg-slate-50 dark:text-slate-200 dark:hover:bg-slate-800"
                    >
                      <ShieldBan className="h-4 w-4 text-slate-400" />
                      屏蔽名单
                    </Link>
                    <div className="my-1 border-t border-slate-100 dark:border-slate-800" />
                    <Link
                      to="/reports/mine"
                      onClick={() => setUserMenuOpen(false)}
                      className="flex items-center gap-2 px-3 py-2 text-sm text-slate-700 hover:bg-slate-50 dark:text-slate-200 dark:hover:bg-slate-800"
                    >
                      <Flag className="h-4 w-4 text-slate-400" />
                      我的举报
                    </Link>
                    <Link
                      to="/appeals/mine"
                      onClick={() => setUserMenuOpen(false)}
                      className="flex items-center gap-2 px-3 py-2 text-sm text-slate-700 hover:bg-slate-50 dark:text-slate-200 dark:hover:bg-slate-800"
                    >
                      <Scale className="h-4 w-4 text-slate-400" />
                      我的申诉
                    </Link>
                  </div>
                )}
              </div>
              <Link
                to="/settings/profile"
                aria-label="资料设置"
                title="资料设置"
                className="hidden rounded-lg p-2 text-slate-500 hover:bg-slate-100 hover:text-slate-800 sm:inline-flex dark:text-slate-400 dark:hover:bg-slate-800"
              >
                <Settings className="h-4 w-4" />
              </Link>
              <button
                type="button"
                onClick={handleLogout}
                aria-label="退出登录"
                title="退出登录"
                className="rounded-lg p-2 text-slate-500 hover:bg-rose-50 hover:text-rose-600 dark:text-slate-400 dark:hover:bg-rose-950/40"
              >
                <LogOut className="h-4 w-4" />
              </button>
            </>
          ) : (
            <div className="flex items-center gap-2">
              <Link
                to="/login"
                className="rounded-lg px-3 py-1.5 text-sm font-medium text-slate-600 hover:bg-slate-100 dark:text-slate-300 dark:hover:bg-slate-800"
              >
                登录
              </Link>
              <Link
                to="/register"
                className="rounded-lg bg-brand-600 px-3 py-1.5 text-sm font-medium text-white transition hover:bg-brand-700"
              >
                注册
              </Link>
            </div>
          )}

          {/* 移动端菜单开关 */}
          <button
            type="button"
            onClick={() => setMobileMenuOpen((prev) => !prev)}
            aria-label="打开菜单"
            className="rounded-lg p-2 text-slate-500 hover:bg-slate-100 md:hidden dark:text-slate-400 dark:hover:bg-slate-800"
          >
            {mobileMenuOpen ? (
              <X className="h-5 w-5" />
            ) : (
              <Menu className="h-5 w-5" />
            )}
          </button>
        </div>
      </div>

      {/* 移动端折叠菜单 */}
      {mobileMenuOpen && (
        <nav className="border-t border-slate-200 bg-white px-4 py-3 md:hidden dark:border-slate-800 dark:bg-slate-900">
          <div className="flex flex-col gap-1">
            <NavLink
              to="/"
              end
              className={navLinkClass}
              onClick={() => setMobileMenuOpen(false)}
            >
              首页
            </NavLink>
            <NavLink
              to="/questions"
              className={navLinkClass}
              onClick={() => setMobileMenuOpen(false)}
            >
              问答
            </NavLink>
            <NavLink
              to="/tags"
              className={navLinkClass}
              onClick={() => setMobileMenuOpen(false)}
            >
              标签
            </NavLink>
            <NavLink
              to="/leaderboard"
              className={navLinkClass}
              onClick={() => setMobileMenuOpen(false)}
            >
              <span className="inline-flex items-center gap-1.5">
                <Trophy className="h-4 w-4" />
                排行榜
              </span>
            </NavLink>
            <NavLink
              to="/badges"
              className={navLinkClass}
              onClick={() => setMobileMenuOpen(false)}
            >
              <span className="inline-flex items-center gap-1.5">
                <Award className="h-4 w-4" />
                徽章
              </span>
            </NavLink>
            <NavLink
              to="/announcements"
              className={navLinkClass}
              onClick={() => setMobileMenuOpen(false)}
            >
              公告
            </NavLink>
            {isLoggedIn && (
              <>
                {canAccessAdmin && (
                  <NavLink
                    to="/admin"
                    className={navLinkClass}
                    onClick={() => setMobileMenuOpen(false)}
                  >
                    <span className="inline-flex items-center gap-1.5 font-medium text-brand-700 dark:text-brand-300">
                      <ShieldCheck className="h-4 w-4" />
                      治理后台
                    </span>
                  </NavLink>
                )}
                <NavLink
                  to="/notifications"
                  className={navLinkClass}
                  onClick={() => setMobileMenuOpen(false)}
                >
                  通知中心
                </NavLink>
                <NavLink
                  to="/messages"
                  className={navLinkClass}
                  onClick={() => setMobileMenuOpen(false)}
                >
                  私信
                </NavLink>
                <NavLink
                  to="/posts/new"
                  className={navLinkClass}
                  onClick={() => setMobileMenuOpen(false)}
                >
                  发布帖子
                </NavLink>
                <NavLink
                  to="/questions/new"
                  className={navLinkClass}
                  onClick={() => setMobileMenuOpen(false)}
                >
                  发起提问
                </NavLink>
                <NavLink
                  to="/me/content"
                  className={navLinkClass}
                  onClick={() => setMobileMenuOpen(false)}
                >
                  我的创作
                </NavLink>
                <NavLink
                  to="/settings/profile"
                  className={navLinkClass}
                  onClick={() => setMobileMenuOpen(false)}
                >
                  <span className="inline-flex items-center gap-1.5">
                    <UserIcon className="h-4 w-4" />
                    资料设置
                  </span>
                </NavLink>
                <NavLink
                  to="/settings/account"
                  className={navLinkClass}
                  onClick={() => setMobileMenuOpen(false)}
                >
                  <span className="inline-flex items-center gap-1.5">
                    <Shield className="h-4 w-4" />
                    账号安全
                  </span>
                </NavLink>
                <NavLink
                  to="/settings/notifications"
                  className={navLinkClass}
                  onClick={() => setMobileMenuOpen(false)}
                >
                  <span className="inline-flex items-center gap-1.5">
                    <Settings className="h-4 w-4" />
                    通知偏好
                  </span>
                </NavLink>
                <NavLink
                  to="/settings/email"
                  className={navLinkClass}
                  onClick={() => setMobileMenuOpen(false)}
                >
                  <span className="inline-flex items-center gap-1.5">
                    <Mail className="h-4 w-4" />
                    邮件偏好
                  </span>
                </NavLink>
                <NavLink
                  to="/settings/blocks"
                  className={navLinkClass}
                  onClick={() => setMobileMenuOpen(false)}
                >
                  <span className="inline-flex items-center gap-1.5">
                    <ShieldBan className="h-4 w-4" />
                    屏蔽名单
                  </span>
                </NavLink>
                <NavLink
                  to="/reports/mine"
                  className={navLinkClass}
                  onClick={() => setMobileMenuOpen(false)}
                >
                  <span className="inline-flex items-center gap-1.5">
                    <Flag className="h-4 w-4" />
                    我的举报
                  </span>
                </NavLink>
                <NavLink
                  to="/appeals/mine"
                  className={navLinkClass}
                  onClick={() => setMobileMenuOpen(false)}
                >
                  <span className="inline-flex items-center gap-1.5">
                    <Scale className="h-4 w-4" />
                    我的申诉
                  </span>
                </NavLink>
              </>
            )}
          </div>
        </nav>
      )}
    </header>
  );
}
