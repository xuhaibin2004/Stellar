import { NavLink } from 'react-router-dom';
import { Bell, Mail, Shield, ShieldBan, User } from 'lucide-react';
import { cn } from '@/utils/cn';

const ITEMS = [
  { to: '/settings/profile', label: '资料设置', icon: User },
  { to: '/settings/account', label: '账号安全', icon: Shield },
  { to: '/settings/notifications', label: '通知偏好', icon: Bell },
  { to: '/settings/email', label: '邮件偏好', icon: Mail },
  { to: '/settings/blocks', label: '屏蔽名单', icon: ShieldBan },
] as const;

/** 个人设置页二级导航栏（/settings/* 共用）。 */
export function SettingsNavTabs() {
  return (
    <nav
      aria-label="设置导航"
      className="mb-6 flex items-center gap-1 overflow-x-auto rounded-xl border border-slate-200 bg-white p-1 dark:border-slate-800 dark:bg-slate-900"
    >
      {ITEMS.map((item) => {
        const Icon = item.icon;
        return (
          <NavLink
            key={item.to}
            to={item.to}
            className={({ isActive }) =>
              cn(
                'inline-flex shrink-0 items-center gap-1.5 rounded-lg px-3.5 py-1.5 text-sm font-medium transition',
                isActive
                  ? 'bg-brand-600 text-white'
                  : 'text-slate-600 hover:bg-slate-100 dark:text-slate-300 dark:hover:bg-slate-800',
              )
            }
          >
            <Icon className="h-4 w-4" />
            {item.label}
          </NavLink>
        );
      })}
    </nav>
  );
}
