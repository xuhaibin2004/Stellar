import { createBrowserRouter, Navigate } from 'react-router-dom';
import { lazy, Suspense, type ReactNode } from 'react';
import { AppLayout } from '@/components/layout/AppLayout';
import { AdminLayout } from '@/components/admin/AdminLayout';
import {
  AdminIndexRedirect,
  AuthGuard,
  GuestGuard,
  RoleGuard,
} from './guards';
import { ListSkeleton } from '@/components/common/LoadingSkeleton';

// 页面一律按路由懒加载：首屏只加载当前路由需要的 chunk，显著降低 LCP
const HomePage = lazy(() =>
  import('@/pages/home/HomePage').then((m) => ({ default: m.HomePage })),
);
const LoginPage = lazy(() =>
  import('@/pages/auth/LoginPage').then((m) => ({ default: m.LoginPage })),
);
const RegisterPage = lazy(() =>
  import('@/pages/auth/RegisterPage').then((m) => ({
    default: m.RegisterPage,
  })),
);
const ForgotPasswordPage = lazy(() =>
  import('@/pages/auth/ForgotPasswordPage').then((m) => ({
    default: m.ForgotPasswordPage,
  })),
);
const ResetPasswordPage = lazy(() =>
  import('@/pages/auth/ResetPasswordPage').then((m) => ({
    default: m.ResetPasswordPage,
  })),
);
const OAuthCallbackPage = lazy(() =>
  import('@/pages/auth/OAuthCallbackPage').then((m) => ({
    default: m.OAuthCallbackPage,
  })),
);
const BoardDetailPage = lazy(() =>
  import('@/pages/board/BoardDetailPage').then((m) => ({
    default: m.BoardDetailPage,
  })),
);
const TagListPage = lazy(() =>
  import('@/pages/tag/TagListPage').then((m) => ({ default: m.TagListPage })),
);
const TagDetailPage = lazy(() =>
  import('@/pages/tag/TagDetailPage').then((m) => ({
    default: m.TagDetailPage,
  })),
);
const SearchPage = lazy(() =>
  import('@/pages/search/SearchPage').then((m) => ({ default: m.SearchPage })),
);
const PostDetailPage = lazy(() =>
  import('@/pages/post/PostDetailPage').then((m) => ({
    default: m.PostDetailPage,
  })),
);
const PostEditorPage = lazy(() =>
  import('@/pages/post/PostEditorPage').then((m) => ({
    default: m.PostEditorPage,
  })),
);
const QuestionListPage = lazy(() =>
  import('@/pages/question/QuestionListPage').then((m) => ({
    default: m.QuestionListPage,
  })),
);
const QuestionDetailPage = lazy(() =>
  import('@/pages/question/QuestionDetailPage').then((m) => ({
    default: m.QuestionDetailPage,
  })),
);
const QuestionEditorPage = lazy(() =>
  import('@/pages/question/QuestionEditorPage').then((m) => ({
    default: m.QuestionEditorPage,
  })),
);
const AnnouncementListPage = lazy(() =>
  import('@/pages/announcement/AnnouncementListPage').then((m) => ({
    default: m.AnnouncementListPage,
  })),
);
const AnnouncementDetailPage = lazy(() =>
  import('@/pages/announcement/AnnouncementDetailPage').then((m) => ({
    default: m.AnnouncementDetailPage,
  })),
);
const UserProfilePage = lazy(() =>
  import('@/pages/user/UserProfilePage').then((m) => ({
    default: m.UserProfilePage,
  })),
);
const ProfileSettingsPage = lazy(() =>
  import('@/pages/user/ProfileSettingsPage').then((m) => ({
    default: m.ProfileSettingsPage,
  })),
);
const MyContentPage = lazy(() =>
  import('@/pages/user/MyContentPage').then((m) => ({
    default: m.MyContentPage,
  })),
);
const NotificationsPage = lazy(() =>
  import('@/pages/notification/NotificationsPage').then((m) => ({
    default: m.NotificationsPage,
  })),
);
const NotificationSettingsPage = lazy(() =>
  import('@/pages/notification/NotificationSettingsPage').then((m) => ({
    default: m.NotificationSettingsPage,
  })),
);
const DigestsPage = lazy(() =>
  import('@/pages/notification/DigestsPage').then((m) => ({
    default: m.DigestsPage,
  })),
);
const DigestDetailPage = lazy(() =>
  import('@/pages/notification/DigestDetailPage').then((m) => ({
    default: m.DigestDetailPage,
  })),
);
const MessagesPage = lazy(() =>
  import('@/pages/message/MessagesPage').then((m) => ({
    default: m.MessagesPage,
  })),
);
const BlockedUsersPage = lazy(() =>
  import('@/pages/user/BlockedUsersPage').then((m) => ({
    default: m.BlockedUsersPage,
  })),
);
const BadgesPage = lazy(() =>
  import('@/pages/growth/BadgesPage').then((m) => ({
    default: m.BadgesPage,
  })),
);
const LeaderboardPage = lazy(() =>
  import('@/pages/growth/LeaderboardPage').then((m) => ({
    default: m.LeaderboardPage,
  })),
);
const AccountSecurityPage = lazy(() =>
  import('@/pages/account/AccountSecurityPage').then((m) => ({
    default: m.AccountSecurityPage,
  })),
);
const EmailConfirmPage = lazy(() =>
  import('@/pages/account/EmailConfirmPage').then((m) => ({
    default: m.EmailConfirmPage,
  })),
);
const AccountDeleteConfirmPage = lazy(() =>
  import('@/pages/account/AccountDeleteConfirmPage').then((m) => ({
    default: m.AccountDeleteConfirmPage,
  })),
);
const EmailPreferencesPage = lazy(() =>
  import('@/pages/email/EmailPreferencesPage').then((m) => ({
    default: m.EmailPreferencesPage,
  })),
);
const UnsubscribePage = lazy(() =>
  import('@/pages/email/UnsubscribePage').then((m) => ({
    default: m.UnsubscribePage,
  })),
);
const MyReportsPage = lazy(() =>
  import('@/pages/report/MyReportsPage').then((m) => ({
    default: m.MyReportsPage,
  })),
);
const MyAppealsPage = lazy(() =>
  import('@/pages/appeal/MyAppealsPage').then((m) => ({
    default: m.MyAppealsPage,
  })),
);
const AppealDetailPage = lazy(() =>
  import('@/pages/appeal/AppealDetailPage').then((m) => ({
    default: m.AppealDetailPage,
  })),
);
const BanAppealPage = lazy(() =>
  import('@/pages/appeal/BanAppealPage').then((m) => ({
    default: m.BanAppealPage,
  })),
);
const AdminStatisticsPage = lazy(() =>
  import('@/pages/admin/AdminStatisticsPage').then((m) => ({
    default: m.AdminStatisticsPage,
  })),
);
const AdminReviewsPage = lazy(() =>
  import('@/pages/admin/AdminReviewsPage').then((m) => ({
    default: m.AdminReviewsPage,
  })),
);
const AdminContentPage = lazy(() =>
  import('@/pages/admin/AdminContentPage').then((m) => ({
    default: m.AdminContentPage,
  })),
);
const AdminReportsPage = lazy(() =>
  import('@/pages/admin/AdminReportsPage').then((m) => ({
    default: m.AdminReportsPage,
  })),
);
const AdminAppealsPage = lazy(() =>
  import('@/pages/admin/AdminAppealsPage').then((m) => ({
    default: m.AdminAppealsPage,
  })),
);
const AdminUsersPage = lazy(() =>
  import('@/pages/admin/AdminUsersPage').then((m) => ({
    default: m.AdminUsersPage,
  })),
);
const AdminLoginAuditsPage = lazy(() =>
  import('@/pages/admin/AdminLoginAuditsPage').then((m) => ({
    default: m.AdminLoginAuditsPage,
  })),
);
const AdminBoardsPage = lazy(() =>
  import('@/pages/admin/AdminBoardsPage').then((m) => ({
    default: m.AdminBoardsPage,
  })),
);
const AdminTagsPage = lazy(() =>
  import('@/pages/admin/AdminTagsPage').then((m) => ({
    default: m.AdminTagsPage,
  })),
);
const AdminBadgesPage = lazy(() =>
  import('@/pages/admin/AdminBadgesPage').then((m) => ({
    default: m.AdminBadgesPage,
  })),
);
const AdminAnnouncementsPage = lazy(() =>
  import('@/pages/admin/AdminAnnouncementsPage').then((m) => ({
    default: m.AdminAnnouncementsPage,
  })),
);
const AdminSensitiveWordsPage = lazy(() =>
  import('@/pages/admin/AdminSensitiveWordsPage').then((m) => ({
    default: m.AdminSensitiveWordsPage,
  })),
);
const AdminLogsPage = lazy(() =>
  import('@/pages/admin/AdminLogsPage').then((m) => ({
    default: m.AdminLogsPage,
  })),
);
const AdminSuppressionsPage = lazy(() =>
  import('@/pages/admin/AdminSuppressionsPage').then((m) => ({
    default: m.AdminSuppressionsPage,
  })),
);
const NotFoundPage = lazy(() =>
  import('@/pages/NotFoundPage').then((m) => ({ default: m.NotFoundPage })),
);

/** 懒加载兜底：路由切换时的骨架屏。 */
function PageFallback() {
  return (
    <div className="py-4">
      <ListSkeleton rows={4} />
    </div>
  );
}

/** 包一层 Suspense 的便捷包装。 */
function lazyPage(node: ReactNode) {
  return <Suspense fallback={<PageFallback />}>{node}</Suspense>;
}

/**
 * 全站路由表。
 *
 * 后端写死的前端落地页路由必须 100% 对齐，禁止改路径：
 * /oauth/github/callback、/reset-password、/account/confirm、/account/delete-confirm、
 * /unsubscribe、/settings/account、/settings/email、/posts/:id、/questions/:id、
 * /users/:id、/notifications、/appeals/mine
 */
export const router = createBrowserRouter([
  {
    element: <AppLayout />,
    children: [
      // ===== 公开页面 =====
      { path: '/', element: lazyPage(<HomePage />) },
      { path: '/boards/:slug', element: lazyPage(<BoardDetailPage />) },
      { path: '/tags', element: lazyPage(<TagListPage />) },
      { path: '/tags/:id', element: lazyPage(<TagDetailPage />) },
      { path: '/search', element: lazyPage(<SearchPage />) },
      { path: '/posts/:id', element: lazyPage(<PostDetailPage />) },
      { path: '/questions', element: lazyPage(<QuestionListPage />) },
      { path: '/questions/:id', element: lazyPage(<QuestionDetailPage />) },
      { path: '/users/:id', element: lazyPage(<UserProfilePage />) },
      { path: '/badges', element: lazyPage(<BadgesPage />) },
      { path: '/leaderboard', element: lazyPage(<LeaderboardPage />) },
      { path: '/announcements', element: lazyPage(<AnnouncementListPage />) },
      {
        path: '/announcements/:id',
        element: lazyPage(<AnnouncementDetailPage />),
      },

      // ===== 后端邮件链接落地页 & 匿名入口（游客可访问，不套 Guard） =====
      { path: '/reset-password', element: lazyPage(<ResetPasswordPage />) },
      { path: '/account/confirm', element: lazyPage(<EmailConfirmPage />) },
      {
        path: '/account/delete-confirm',
        element: lazyPage(<AccountDeleteConfirmPage />),
      },
      { path: '/unsubscribe', element: lazyPage(<UnsubscribePage />) },
      { path: '/appeals/ban', element: lazyPage(<BanAppealPage />) },
      {
        path: '/oauth/github/callback',
        element: lazyPage(<OAuthCallbackPage />),
      },

      // ===== 游客专属 =====
      {
        element: <GuestGuard />,
        children: [
          { path: '/login', element: lazyPage(<LoginPage />) },
          { path: '/register', element: lazyPage(<RegisterPage />) },
          {
            path: '/forgot-password',
            element: lazyPage(<ForgotPasswordPage />),
          },
        ],
      },

      // ===== 需登录 =====
      {
        element: <AuthGuard />,
        children: [
          { path: '/posts/new', element: lazyPage(<PostEditorPage />) },
          { path: '/posts/:id/edit', element: lazyPage(<PostEditorPage />) },
          { path: '/questions/new', element: lazyPage(<QuestionEditorPage />) },
          {
            path: '/questions/:id/edit',
            element: lazyPage(<QuestionEditorPage />),
          },
          {
            path: '/settings/profile',
            element: lazyPage(<ProfileSettingsPage />),
          },
          {
            path: '/settings/account',
            element: lazyPage(<AccountSecurityPage />),
          },
          {
            path: '/settings/notifications',
            element: lazyPage(<NotificationSettingsPage />),
          },
          {
            path: '/settings/email',
            element: lazyPage(<EmailPreferencesPage />),
          },
          {
            path: '/settings/blocks',
            element: lazyPage(<BlockedUsersPage />),
          },
          { path: '/me/content', element: lazyPage(<MyContentPage />) },
          { path: '/notifications', element: lazyPage(<NotificationsPage />) },
          {
            path: '/notifications/digests',
            element: lazyPage(<DigestsPage />),
          },
          {
            path: '/notifications/digests/:id',
            element: lazyPage(<DigestDetailPage />),
          },
          { path: '/messages', element: lazyPage(<MessagesPage />) },
          {
            path: '/messages/:conversationId',
            element: lazyPage(<MessagesPage />),
          },
          { path: '/reports/mine', element: lazyPage(<MyReportsPage />) },
          { path: '/appeals/mine', element: lazyPage(<MyAppealsPage />) },
          { path: '/appeals/:id', element: lazyPage(<AppealDetailPage />) },
        ],
      },

      // 兼容旧路径
      { path: '/post/:id', element: <Navigate to="/posts/:id" replace /> },
      { path: '*', element: lazyPage(<NotFoundPage />) },
    ],
  },

  // ===== 管理后台独立布局（MODERATOR + ADMIN） =====
  {
    path: '/admin',
    element: <RoleGuard roles={['MODERATOR', 'ADMIN']} />,
    children: [
      {
        element: <AdminLayout />,
        children: [
          { index: true, element: <AdminIndexRedirect /> },
          { path: 'reviews', element: lazyPage(<AdminReviewsPage />) },
          { path: 'content', element: lazyPage(<AdminContentPage />) },
          { path: 'reports', element: lazyPage(<AdminReportsPage />) },
          { path: 'appeals', element: lazyPage(<AdminAppealsPage />) },
          { path: 'users', element: lazyPage(<AdminUsersPage />) },

          // ===== 仅 ADMIN 可访问 =====
          {
            element: <RoleGuard roles={['ADMIN']} />,
            children: [
              {
                path: 'statistics',
                element: lazyPage(<AdminStatisticsPage />),
              },
              {
                path: 'login-audits',
                element: lazyPage(<AdminLoginAuditsPage />),
              },
              { path: 'boards', element: lazyPage(<AdminBoardsPage />) },
              { path: 'tags', element: lazyPage(<AdminTagsPage />) },
              { path: 'badges', element: lazyPage(<AdminBadgesPage />) },
              {
                path: 'announcements',
                element: lazyPage(<AdminAnnouncementsPage />),
              },
              {
                path: 'sensitive-words',
                element: lazyPage(<AdminSensitiveWordsPage />),
              },
              { path: 'logs', element: lazyPage(<AdminLogsPage />) },
              {
                path: 'suppressions',
                element: lazyPage(<AdminSuppressionsPage />),
              },
            ],
          },
        ],
      },
    ],
  },
]);
