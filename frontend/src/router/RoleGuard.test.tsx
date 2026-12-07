import { describe, expect, it } from 'vitest';
import { http, HttpResponse } from 'msw';
import { Route, Routes } from 'react-router-dom';
import { screen, waitFor } from '@testing-library/react';
import { server } from '@/test/msw/server';
import { renderWithProviders } from '@/test/utils';
import { useAuthStore } from '@/stores/authStore';
import { AdminIndexRedirect, RoleGuard } from './guards';
import { AdminLayout } from '@/components/admin/AdminLayout';
import type { UserRole } from '@/types/auth';

function loginAs(role: UserRole) {
  useAuthStore.getState().setSession({
    accessToken: 'test-token',
    refreshToken: 'test-refresh',
    user: {
      id: '100',
      username: `user_${role.toLowerCase()}`,
      nickname: role,
      avatarUrl: null,
      role,
      techTags: [],
    },
  });
}

function setupAdminShellHandlers() {
  server.use(
    http.get(
      '*/api/notifications/stream',
      () =>
        new HttpResponse('', {
          status: 200,
          headers: { 'Content-Type': 'text/event-stream' },
        }),
    ),
    http.get('*/api/admin/reviews/counts', () =>
      HttpResponse.json({
        code: 0,
        message: 'ok',
        data: { post: 2, question: 1, answer: 0, total: 3 },
      }),
    ),
    http.get('*/api/admin/appeals/counts', () =>
      HttpResponse.json({
        code: 0,
        message: 'ok',
        data: { total: 4, byType: { USER_BAN: 1 } },
      }),
    ),
  );
}

function AdminTestRouter({ initialEntries }: { initialEntries: string[] }) {
  return renderWithProviders(
    <Routes>
      <Route path="/login" element={<div>LOGIN_PAGE</div>} />
      <Route path="/admin" element={<RoleGuard roles={['MODERATOR', 'ADMIN']} />}>
        <Route element={<AdminLayout />}>
          <Route index element={<AdminIndexRedirect />} />
          <Route path="reviews" element={<div>REVIEWS_PAGE</div>} />
          <Route path="content" element={<div>CONTENT_PAGE</div>} />
          <Route path="reports" element={<div>REPORTS_PAGE</div>} />
          <Route path="appeals" element={<div>APPEALS_PAGE</div>} />
          <Route path="users" element={<div>USERS_PAGE</div>} />
          <Route element={<RoleGuard roles={['ADMIN']} />}>
            <Route path="statistics" element={<div>STATISTICS_PAGE</div>} />
            <Route path="login-audits" element={<div>LOGIN_AUDITS_PAGE</div>} />
            <Route path="boards" element={<div>BOARDS_PAGE</div>} />
            <Route path="tags" element={<div>TAGS_PAGE</div>} />
            <Route path="badges" element={<div>BADGES_PAGE</div>} />
            <Route
              path="announcements"
              element={<div>ANNOUNCEMENTS_PAGE</div>}
            />
            <Route
              path="sensitive-words"
              element={<div>SENSITIVE_WORDS_PAGE</div>}
            />
            <Route path="logs" element={<div>LOGS_PAGE</div>} />
            <Route
              path="suppressions"
              element={<div>SUPPRESSIONS_PAGE</div>}
            />
          </Route>
        </Route>
      </Route>
    </Routes>,
    { initialEntries },
  );
}

describe('RoleGuard 与管理后台权限隔离', () => {
  it('未登录访问 /admin 重定向至 /login', () => {
    AdminTestRouter({ initialEntries: ['/admin/reviews'] });
    expect(screen.getByText('LOGIN_PAGE')).toBeInTheDocument();
  });

  it('普通用户 USER 访问 /admin 显示 403 无权访问页', () => {
    loginAs('USER');
    AdminTestRouter({ initialEntries: ['/admin/reviews'] });
    expect(screen.getByText('无权访问该管理页面')).toBeInTheDocument();
    expect(screen.queryByText('REVIEWS_PAGE')).not.toBeInTheDocument();
  });

  it('版主 MODERATOR 访问 /admin 自动进入审核队列，并隐藏/拦截 ADMIN 专属路由', async () => {
    loginAs('MODERATOR');
    setupAdminShellHandlers();

    const { unmount } = AdminTestRouter({ initialEntries: ['/admin'] });
    await waitFor(() => {
      expect(screen.getByText('REVIEWS_PAGE')).toBeInTheDocument();
    });
    expect(screen.queryByRole('link', { name: /数据统计/ })).not.toBeInTheDocument();
    expect(screen.queryByRole('link', { name: /登录审计/ })).not.toBeInTheDocument();
    expect(screen.getByRole('link', { name: /审核队列/ })).toBeInTheDocument();
    unmount();

    // 直接访问 /admin/statistics 被 403 拦截
    const statsRender = AdminTestRouter({ initialEntries: ['/admin/statistics'] });
    await waitFor(() => {
      expect(screen.getByText('无权访问该管理页面')).toBeInTheDocument();
    });
    statsRender.unmount();

    // 直接访问 /admin/login-audits 被 403 拦截
    const loginAuditRender = AdminTestRouter({
      initialEntries: ['/admin/login-audits'],
    });
    await waitFor(() => {
      expect(screen.getByText('无权访问该管理页面')).toBeInTheDocument();
    });
    loginAuditRender.unmount();

    // 直接访问 Phase 4B 运营配置路由均被 403 拦截
    for (const path of [
      '/admin/boards',
      '/admin/tags',
      '/admin/badges',
      '/admin/announcements',
      '/admin/sensitive-words',
      '/admin/logs',
      '/admin/suppressions',
    ]) {
      const guardRender = AdminTestRouter({ initialEntries: [path] });
      await waitFor(() => {
        expect(screen.getByText('无权访问该管理页面')).toBeInTheDocument();
      });
      guardRender.unmount();
    }
  });

  it('管理员 ADMIN 访问 /admin 自动进入 /admin/statistics 且放行全量 14 项菜单（无 4B 占位）', async () => {
    loginAs('ADMIN');
    setupAdminShellHandlers();

    AdminTestRouter({ initialEntries: ['/admin'] });
    await waitFor(() => {
      expect(screen.getByText('STATISTICS_PAGE')).toBeInTheDocument();
    });
    for (const navLabel of [
      '数据统计',
      '审核队列',
      '内容管理',
      '举报工单',
      '申诉审理',
      '用户管理',
      '登录审计',
      '板块管理',
      '标签管理',
      '徽章管理',
      '公告管理',
      '敏感词库',
      '操作日志',
      '邮件抑制',
    ]) {
      expect(screen.getByRole('link', { name: new RegExp(navLabel) })).toBeInTheDocument();
    }
    expect(screen.queryByText('4B')).not.toBeInTheDocument();
  });
});
