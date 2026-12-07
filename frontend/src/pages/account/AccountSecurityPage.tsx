import { useSearchParams } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import {
  Database,
  History,
  Laptop,
  ShieldCheck,
  ShieldEllipsis,
} from 'lucide-react';
import { getAccountSecurity } from '@/api/account';
import { DataPrivacySection } from '@/components/account/DataPrivacySection';
import { LoginHistorySection } from '@/components/account/LoginHistorySection';
import { SecurityOverviewSection } from '@/components/account/SecurityOverviewSection';
import { SessionsSection } from '@/components/account/SessionsSection';
import { TwoFactorSection } from '@/components/account/TwoFactorSection';
import { SettingsNavTabs } from '@/components/common/SettingsNavTabs';
import { ErrorState, ListSkeleton } from '@/components/common/LoadingSkeleton';
import { cn } from '@/utils/cn';

type SecurityTab = 'overview' | '2fa' | 'sessions' | 'history' | 'privacy';

const TABS: {
  value: SecurityTab;
  label: string;
  icon: typeof ShieldEllipsis;
}[] = [
  { value: 'overview', label: '安全概览', icon: ShieldEllipsis },
  { value: '2fa', label: '两步验证', icon: ShieldCheck },
  { value: 'sessions', label: '登录设备', icon: Laptop },
  { value: 'history', label: '登录历史', icon: History },
  { value: 'privacy', label: '数据与隐私', icon: Database },
];

const VALID_TABS = new Set<SecurityTab>(TABS.map((t) => t.value));

/** 账号安全中心：/settings/account（需登录）。 */
export function AccountSecurityPage() {
  const [searchParams, setSearchParams] = useSearchParams();
  const rawTab = searchParams.get('tab') as SecurityTab | null;
  const tab: SecurityTab = rawTab && VALID_TABS.has(rawTab) ? rawTab : 'overview';

  const security = useQuery({
    queryKey: ['account-security'],
    queryFn: getAccountSecurity,
  });

  const switchTab = (next: SecurityTab) => {
    if (next === 'overview') {
      setSearchParams({});
    } else {
      setSearchParams({ tab: next });
    }
  };

  return (
    <div className="mx-auto max-w-3xl">
      <h1 className="mb-4 text-xl font-semibold text-slate-900 dark:text-slate-100">
        账号安全中心
      </h1>

      <SettingsNavTabs />

      {/* 子分区切换 */}
      <div
        role="tablist"
        aria-label="账号安全功能"
        className="mb-6 flex items-center gap-1 overflow-x-auto rounded-xl border border-slate-200 bg-white p-1 dark:border-slate-800 dark:bg-slate-900"
      >
        {TABS.map((item) => {
          const Icon = item.icon;
          const active = tab === item.value;
          return (
            <button
              key={item.value}
              type="button"
              role="tab"
              aria-selected={active}
              onClick={() => switchTab(item.value)}
              className={cn(
                'inline-flex shrink-0 items-center gap-1.5 rounded-lg px-3.5 py-1.5 text-sm font-medium transition',
                active
                  ? 'bg-slate-900 text-white dark:bg-slate-100 dark:text-slate-900'
                  : 'text-slate-600 hover:bg-slate-100 dark:text-slate-300 dark:hover:bg-slate-800',
              )}
            >
              <Icon className="h-4 w-4" />
              {item.label}
            </button>
          );
        })}
      </div>

      {security.isLoading ? (
        <ListSkeleton rows={4} />
      ) : security.isError || !security.data ? (
        <ErrorState
          message={
            security.error instanceof Error
              ? security.error.message
              : '账号安全状态加载失败'
          }
          onRetry={() => void security.refetch()}
        />
      ) : (
        <>
          {tab === 'overview' && (
            <SecurityOverviewSection security={security.data} />
          )}
          {tab === '2fa' && (
            <TwoFactorSection
              security={security.data}
              onGoVerifyEmail={() => switchTab('overview')}
              onGoSetPassword={() => switchTab('overview')}
            />
          )}
          {tab === 'sessions' && <SessionsSection />}
          {tab === 'history' && <LoginHistorySection />}
          {tab === 'privacy' && (
            <DataPrivacySection
              security={security.data}
              onGoVerifyEmail={() => switchTab('overview')}
              onGoSetPassword={() => switchTab('overview')}
            />
          )}
        </>
      )}
    </div>
  );
}
