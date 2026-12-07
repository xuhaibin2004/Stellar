import { useState, type ComponentType } from 'react';
import { Link, NavLink, Outlet, useLocation } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import {
  ArrowLeft,
  Award,
  BarChart3,
  CheckSquare,
  FileSearch,
  Flag,
  FolderKanban,
  Layers,
  MailWarning,
  Megaphone,
  Menu,
  Moon,
  Scale,
  ShieldAlert,
  ShieldCheck,
  Sparkles,
  Sun,
  Tag,
  Users,
  X,
} from 'lucide-react';
import { useAuthStore } from '@/stores/authStore';
import { useThemeStore, type ThemeMode } from '@/stores/themeStore';
import { useRealtimeStream } from '@/realtime/useRealtimeStream';
import { getReviewCounts } from '@/api/adminReview';
import { getAdminAppealCounts } from '@/api/adminAppeal';
import type { UserRole } from '@/types/auth';
import { USER_ROLE_META } from '@/utils/adminLabels';
import { cn } from '@/utils/cn';
import { toast } from 'sonner';

interface AdminNavItem {
  to: string;
  label: string;
  icon: ComponentType<{ className?: string }>;
  roles: UserRole[];
  badgeKey?: 'reviews' | 'appeals';
}

interface AdminNavGroup {
  title: string;
  items: AdminNavItem[];
}

const ADMIN_NAV_GROUPS: AdminNavGroup[] = [
  {
    title: '治理与风控',
    items: [
      {
        to: '/admin/statistics',
        label: '数据统计',
        icon: BarChart3,
        roles: ['ADMIN'],
      },
      {
        to: '/admin/reviews',
        label: '审核队列',
        icon: CheckSquare,
        roles: ['MODERATOR', 'ADMIN'],
        badgeKey: 'reviews',
      },
      {
        to: '/admin/content',
        label: '内容管理',
        icon: Layers,
        roles: ['MODERATOR', 'ADMIN'],
      },
      {
        to: '/admin/reports',
        label: '举报工单',
        icon: Flag,
        roles: ['MODERATOR', 'ADMIN'],
      },
      {
        to: '/admin/appeals',
        label: '申诉审理',
        icon: Scale,
        roles: ['MODERATOR', 'ADMIN'],
        badgeKey: 'appeals',
      },
      {
        to: '/admin/users',
        label: '用户管理',
        icon: Users,
        roles: ['MODERATOR', 'ADMIN'],
      },
      {
        to: '/admin/login-audits',
        label: '登录审计',
        icon: ShieldCheck,
        roles: ['ADMIN'],
      },
    ],
  },
  {
    title: '运营与配置',
    items: [
      {
        to: '/admin/boards',
        label: '板块管理',
        icon: FolderKanban,
        roles: ['ADMIN'],
      },
      {
        to: '/admin/tags',
        label: '标签管理',
        icon: Tag,
        roles: ['ADMIN'],
      },
      {
        to: '/admin/badges',
        label: '徽章管理',
        icon: Award,
        roles: ['ADMIN'],
      },
      {
        to: '/admin/announcements',
        label: '公告管理',
        icon: Megaphone,
        roles: ['ADMIN'],
      },
      {
        to: '/admin/sensitive-words',
        label: '敏感词库',
        icon: ShieldAlert,
        roles: ['ADMIN'],
      },
      {
        to: '/admin/logs',
        label: '操作日志',
        icon: FileSearch,
        roles: ['ADMIN'],
      },
      {
        to: '/admin/suppressions',
        label: '邮件抑制',
        icon: MailWarning,
        roles: ['ADMIN'],
      },
    ],
  },
];

const ALL_NAV_ITEMS = ADMIN_NAV_GROUPS.flatMap((g) => g.items);

const THEME_CYCLE: ThemeMode[] = ['light', 'dark', 'system'];
const THEME_LABEL: Record<ThemeMode, string> = {
  light: '明亮',
  dark: '暗色',
  system: '跟随系统',
};

/** 独立管理后台外壳：固定侧边栏 + 实时角标 + 顶栏面包屑 + 返回社区主站 + SSE 监听。 */
export function AdminLayout() {
  useRealtimeStream();
  const user = useAuthStore((state) => state.user);
  const { mode, setMode } = useThemeStore();
  const location = useLocation();
  const [drawerOpen, setDrawerOpen] = useState(false);

  const canAccessAdmin = Boolean(
    user && (user.role === 'MODERATOR' || user.role === 'ADMIN'),
  );

  const reviewCounts = useQuery({
    queryKey: ['admin-review-counts'],
    queryFn: getReviewCounts,
    enabled: canAccessAdmin,
    staleTime: 30_000,
    refetchInterval: 60_000,
  });

  const appealCounts = useQuery({
    queryKey: ['admin-appeal-counts'],
    queryFn: getAdminAppealCounts,
    enabled: canAccessAdmin,
    staleTime: 30_000,
    refetchInterval: 60_000,
  });

  const currentRole = user?.role ?? 'USER';
  const visibleGroups = ADMIN_NAV_GROUPS.map((group) => ({
    ...group,
    items: group.items.filter((item) => item.roles.includes(currentRole)),
  })).filter((group) => group.items.length > 0);

  const currentNav = ALL_NAV_ITEMS.find((item) =>
    location.pathname.startsWith(item.to),
  );

  const badgeCount = (key?: 'reviews' | 'appeals') => {
    if (key === 'reviews') return reviewCounts.data?.total ?? 0;
    if (key === 'appeals') return appealCounts.data?.total ?? 0;
    return 0;
  };

  const cycleTheme = () => {
    const next =
      THEME_CYCLE[(THEME_CYCLE.indexOf(mode) + 1) % THEME_CYCLE.length];
    setMode(next);
    toast.success(`主题：${THEME_LABEL[next]}`);
  };

  const renderNavLinks = (onItemClick?: () => void) => (
    <div className="space-y-6">
      {visibleGroups.map((group) => (
        <div key={group.title}>
          <p className="mb-2 px-3 text-[11px] font-semibold tracking-wider text-slate-400 uppercase dark:text-slate-500">
            {group.title}
          </p>
          <ul className="space-y-1">
            {group.items.map((item) => {
              const Icon = item.icon;
              const count = badgeCount(item.badgeKey);
              return (
                <li key={item.to}>
                  <NavLink
                    to={item.to}
                    onClick={onItemClick}
                    className={({ isActive }) =>
                      cn(
                        'flex items-center gap-2.5 rounded-lg px-3 py-2 text-sm font-medium transition',
                        isActive
                          ? 'bg-brand-50 text-brand-700 dark:bg-brand-950/60 dark:text-brand-300'
                          : 'text-slate-600 hover:bg-slate-100 hover:text-slate-900 dark:text-slate-300 dark:hover:bg-slate-800 dark:hover:text-slate-100',
                      )
                    }
                  >
                    <Icon className="h-4 w-4 shrink-0" />
                    <span className="flex-1 truncate">{item.label}</span>
                    {count > 0 && (
                      <span className="rounded-full bg-rose-500 px-1.5 py-0.5 text-[11px] leading-none font-semibold text-white">
                        {count > 99 ? '99+' : count}
                      </span>
                    )}
                  </NavLink>
                </li>
              );
            })}
          </ul>
        </div>
      ))}
    </div>
  );

  const roleMeta = USER_ROLE_META[currentRole];

  return (
    <div className="flex min-h-screen bg-slate-50 text-slate-900 dark:bg-slate-950 dark:text-slate-100">
      {/* 桌面端固定侧栏 */}
      <aside className="hidden w-60 shrink-0 flex-col border-r border-slate-200 bg-white lg:flex dark:border-slate-800 dark:bg-slate-900">
        <div className="flex h-14 items-center gap-2 border-b border-slate-200 px-4 dark:border-slate-800">
          <Sparkles className="h-5 w-5 text-brand-600 dark:text-brand-400" />
          <span className="font-semibold text-slate-900 dark:text-slate-100">
            繁星阁 · 治理后台
          </span>
        </div>
        <nav className="flex-1 overflow-y-auto px-3 py-4">
          {renderNavLinks()}
        </nav>
        <div className="border-t border-slate-200 p-3 dark:border-slate-800">
          <Link
            to="/"
            className="flex items-center justify-center gap-2 rounded-lg border border-slate-200 px-3 py-2 text-sm font-medium text-slate-600 transition hover:bg-slate-50 hover:text-slate-900 dark:border-slate-700 dark:text-slate-300 dark:hover:bg-slate-800"
          >
            <ArrowLeft className="h-4 w-4" />
            返回社区主站
          </Link>
        </div>
      </aside>

      {/* 移动端侧滑抽屉 */}
      {drawerOpen && (
        <div
          className="fixed inset-0 z-50 flex lg:hidden"
          role="dialog"
          aria-modal="true"
          aria-label="后台导航菜单"
        >
          <div
            className="fixed inset-0 bg-slate-900/50 backdrop-blur-xs"
            onClick={() => setDrawerOpen(false)}
          />
          <aside className="relative z-10 flex w-64 max-w-[80vw] flex-col bg-white shadow-xl dark:bg-slate-900">
            <div className="flex h-14 items-center justify-between border-b border-slate-200 px-4 dark:border-slate-800">
              <div className="flex items-center gap-2 font-semibold">
                <Sparkles className="h-5 w-5 text-brand-600 dark:text-brand-400" />
                <span>治理后台</span>
              </div>
              <button
                type="button"
                onClick={() => setDrawerOpen(false)}
                aria-label="关闭导航"
                className="rounded-lg p-1.5 text-slate-400 hover:bg-slate-100 dark:hover:bg-slate-800"
              >
                <X className="h-4 w-4" />
              </button>
            </div>
            <nav className="flex-1 overflow-y-auto px-3 py-4">
              {renderNavLinks(() => setDrawerOpen(false))}
            </nav>
            <div className="border-t border-slate-200 p-3 dark:border-slate-800">
              <Link
                to="/"
                onClick={() => setDrawerOpen(false)}
                className="flex items-center justify-center gap-2 rounded-lg border border-slate-200 px-3 py-2 text-sm font-medium text-slate-600 hover:bg-slate-50 dark:border-slate-700 dark:text-slate-300 dark:hover:bg-slate-800"
              >
                <ArrowLeft className="h-4 w-4" />
                返回社区主站
              </Link>
            </div>
          </aside>
        </div>
      )}

      {/* 右侧主区 */}
      <div className="flex min-w-0 flex-1 flex-col">
        <header className="sticky top-0 z-30 flex h-14 items-center justify-between gap-3 border-b border-slate-200 bg-white/90 px-4 backdrop-blur-md lg:px-6 dark:border-slate-800 dark:bg-slate-900/90">
          <div className="flex min-w-0 items-center gap-3">
            <button
              type="button"
              onClick={() => setDrawerOpen(true)}
              aria-label="打开导航"
              className="rounded-lg p-2 text-slate-500 hover:bg-slate-100 lg:hidden dark:text-slate-400 dark:hover:bg-slate-800"
            >
              <Menu className="h-5 w-5" />
            </button>
            <nav
              aria-label="面包屑"
              className="flex min-w-0 items-center gap-2 text-sm"
            >
              <Link
                to="/admin"
                className="text-slate-400 hover:text-slate-700 dark:hover:text-slate-200"
              >
                治理后台
              </Link>
              <span className="text-slate-300 dark:text-slate-600">/</span>
              <span className="truncate font-semibold text-slate-900 dark:text-slate-100">
                {currentNav?.label ?? '工作台'}
              </span>
            </nav>
          </div>

          <div className="flex shrink-0 items-center gap-2">
            {user && (
              <div className="hidden items-center gap-2 sm:flex">
                <span className="text-xs text-slate-500 dark:text-slate-400">
                  {user.nickname}
                </span>
                <span
                  className={cn(
                    'rounded-full px-2 py-0.5 text-xs font-medium',
                    roleMeta.badgeClass,
                  )}
                >
                  {roleMeta.label}
                </span>
              </div>
            )}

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

            <Link
              to="/"
              className="inline-flex items-center gap-1 rounded-lg border border-slate-200 px-2.5 py-1.5 text-xs font-medium text-slate-600 hover:bg-slate-50 lg:hidden dark:border-slate-700 dark:text-slate-300 dark:hover:bg-slate-800"
            >
              <ArrowLeft className="h-3.5 w-3.5" />
              主站
            </Link>
          </div>
        </header>

        <main className="mx-auto w-full max-w-7xl flex-1 px-4 py-6 lg:px-6">
          <Outlet />
        </main>
      </div>
    </div>
  );
}
