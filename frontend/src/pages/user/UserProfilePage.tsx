import { useEffect, useRef, useState } from 'react';
import {
  Link,
  useLocation,
  useNavigate,
  useParams,
  useSearchParams,
} from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import {
  Award,
  Calendar,
  ExternalLink,
  Flag,
  Mail,
  MoreHorizontal,
  Settings,
  ShieldBan,
  Users,
} from 'lucide-react';
import { getUserProfile } from '@/api/user';
import { listPosts } from '@/api/post';
import { listQuestions } from '@/api/question';
import { listFollowers, listFollowing } from '@/api/social';
import { listBadges, listUserReputationLogs } from '@/api/growth';
import { Avatar, PostCard } from '@/components/content/PostCard';
import { QuestionCard } from '@/components/content/QuestionCard';
import {
  DetailSkeleton,
  ErrorState,
  ListSkeleton,
} from '@/components/common/LoadingSkeleton';
import { EmptyState } from '@/components/common/EmptyState';
import { Pagination } from '@/components/content/Pagination';
import { FollowButton } from '@/components/social/FollowButton';
import { BlockUserButton } from '@/components/social/BlockUserButton';
import { BadgeGrid } from '@/components/social/BadgeGrid';
import { StartMessageModal } from '@/components/message/StartMessageModal';
import { ReportModal } from '@/components/report/ReportModal';
import { useAuthStore } from '@/stores/authStore';
import { formatDate, formatDateTime } from '@/utils/format';
import { cn } from '@/utils/cn';

type Tab =
  | 'posts'
  | 'questions'
  | 'reputation'
  | 'badges'
  | 'followers'
  | 'following';

const VALID_TABS = new Set<Tab>([
  'posts',
  'questions',
  'reputation',
  'badges',
  'followers',
  'following',
]);

const ROLE_LABEL: Record<string, string> = {
  USER: '成员',
  MODERATOR: '版主',
  ADMIN: '管理员',
};

/** 公开个人主页：/users/:id */
export function UserProfilePage() {
  const { id = '' } = useParams();
  const navigate = useNavigate();
  const location = useLocation();
  const [searchParams, setSearchParams] = useSearchParams();
  const currentUser = useAuthStore((state) => state.user);
  const isLoggedIn = Boolean(useAuthStore((state) => state.accessToken));
  const isSelf = Boolean(currentUser && currentUser.id === id);

  const rawTab = searchParams.get('tab') as Tab | null;
  const tab: Tab = rawTab && VALID_TABS.has(rawTab) ? rawTab : 'posts';

  const [page, setPage] = useState(1);
  const [messageModalOpen, setMessageModalOpen] = useState(false);
  const [reportModalOpen, setReportModalOpen] = useState(false);
  const [moreMenuOpen, setMoreMenuOpen] = useState(false);
  const moreMenuRef = useRef<HTMLDivElement | null>(null);

  useEffect(() => {
    setPage(1);
    setMessageModalOpen(false);
    setMoreMenuOpen(false);
  }, [id]);

  useEffect(() => {
    if (!moreMenuOpen) return;
    const handleClickOutside = (e: MouseEvent) => {
      if (
        moreMenuRef.current &&
        !moreMenuRef.current.contains(e.target as Node)
      ) {
        setMoreMenuOpen(false);
      }
    };
    const handleKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') setMoreMenuOpen(false);
    };
    document.addEventListener('mousedown', handleClickOutside);
    window.addEventListener('keydown', handleKey);
    return () => {
      document.removeEventListener('mousedown', handleClickOutside);
      window.removeEventListener('keydown', handleKey);
    };
  }, [moreMenuOpen]);

  const switchTab = (next: Tab) => {
    setPage(1);
    if (next === 'posts') {
      setSearchParams({});
    } else {
      setSearchParams({ tab: next });
    }
  };

  const profile = useQuery({
    queryKey: ['user-profile', id],
    queryFn: () => getUserProfile(id),
    enabled: Boolean(id),
  });

  const isBlockedShell = Boolean(profile.data?.blocked);

  const posts = useQuery({
    queryKey: ['user-posts', id, page],
    queryFn: () => listPosts({ authorId: id, page, pageSize: 10 }),
    enabled: !isBlockedShell && tab === 'posts' && Boolean(id),
  });

  const questions = useQuery({
    queryKey: ['user-questions', id, page],
    queryFn: () => listQuestions({ authorId: id, page, pageSize: 10 }),
    enabled: !isBlockedShell && tab === 'questions' && Boolean(id),
  });

  const reputationLogs = useQuery({
    queryKey: ['user-reputation', id, page],
    queryFn: () => listUserReputationLogs(id, page, 10),
    enabled: !isBlockedShell && tab === 'reputation' && Boolean(id),
  });

  const badges = useQuery({
    queryKey: ['user-badges', id],
    queryFn: () => listBadges(id),
    enabled: !isBlockedShell && tab === 'badges' && Boolean(id),
  });

  const followers = useQuery({
    queryKey: ['user-followers', id, page],
    queryFn: () => listFollowers(id, page, 10),
    enabled: !isBlockedShell && tab === 'followers' && Boolean(id),
  });

  const following = useQuery({
    queryKey: ['user-following', id, page],
    queryFn: () => listFollowing(id, page, 10),
    enabled: !isBlockedShell && tab === 'following' && Boolean(id),
  });

  if (profile.isLoading) return <DetailSkeleton />;
  if (profile.isError || !profile.data) {
    return (
      <ErrorState
        message={
          profile.error instanceof Error ? profile.error.message : '用户不存在'
        }
        onRetry={() => void profile.refetch()}
      />
    );
  }

  const user = profile.data;

  const handleSendMessageClick = () => {
    if (!isLoggedIn) {
      const redirect = encodeURIComponent(
        `${location.pathname}${location.search}`,
      );
      navigate(`/login?redirect=${redirect}`);
      return;
    }
    setMessageModalOpen(true);
  };

  // 声望等级进度（拉黑壳页时 reputation 为 null）
  const reputation = user.reputation ?? 0;
  const progress =
    user.nextLevelReputation && user.nextLevelReputation > 0
      ? Math.min(
          100,
          Math.round((reputation / user.nextLevelReputation) * 100),
        )
      : 100;

  return (
    <div className="mx-auto max-w-4xl">
      {/* 头部 */}
      <div className="rounded-xl border border-slate-200 bg-white p-6 dark:border-slate-800 dark:bg-slate-900">
        <div className="flex flex-wrap items-start gap-4">
          <Avatar
            nickname={user.nickname}
            avatarUrl={user.avatarUrl}
            size="lg"
          />

          <div className="min-w-0 flex-1">
            <div className="flex flex-wrap items-center gap-2">
              <h1 className="text-xl font-semibold text-slate-900 dark:text-slate-100">
                {user.nickname}
              </h1>
              <span className="rounded-full bg-slate-100 px-2 py-0.5 text-xs font-medium text-slate-600 dark:bg-slate-800 dark:text-slate-300">
                {ROLE_LABEL[user.role] ?? user.role}
              </span>
            </div>
            <p className="mt-0.5 text-sm text-slate-400">@{user.username}</p>

            {user.bio && (
              <p className="mt-2 text-sm text-slate-600 dark:text-slate-300">
                {user.bio}
              </p>
            )}

            {user.techTags.length > 0 && (
              <div className="mt-3 flex flex-wrap gap-1.5">
                {user.techTags.map((tag) => (
                  <span
                    key={tag}
                    className="rounded-full bg-brand-50 px-2.5 py-0.5 text-xs font-medium text-brand-700 dark:bg-brand-950/60 dark:text-brand-300"
                  >
                    {tag}
                  </span>
                ))}
              </div>
            )}

            <p className="mt-3 flex items-center gap-1.5 text-xs text-slate-400">
              <Calendar className="h-3.5 w-3.5" />
              加入于 {formatDate(user.createdAt)}
            </p>
          </div>

          {isSelf ? (
            <div className="flex gap-2">
              <Link
                to="/settings/profile"
                className="inline-flex items-center gap-1.5 rounded-lg border border-slate-300 px-3 py-1.5 text-sm text-slate-700 hover:bg-slate-50 dark:border-slate-600 dark:text-slate-200 dark:hover:bg-slate-800"
              >
                <Settings className="h-4 w-4" />
                编辑资料
              </Link>
              <Link
                to="/me/content"
                className="inline-flex items-center gap-1.5 rounded-lg bg-brand-600 px-3 py-1.5 text-sm font-medium text-white hover:bg-brand-700"
              >
                创作中心
              </Link>
            </div>
          ) : user.blocked ? (
            <BlockUserButton
              userId={user.id}
              nickname={user.nickname}
              blocked={user.blocked}
            />
          ) : (
            <div className="flex items-center gap-2">
              <FollowButton userId={user.id} followed={user.followed} />

              <button
                type="button"
                onClick={handleSendMessageClick}
                className="inline-flex items-center gap-1.5 rounded-lg border border-slate-300 bg-white px-3.5 py-1.5 text-sm font-medium text-slate-700 transition hover:bg-slate-50 dark:border-slate-600 dark:bg-slate-800 dark:text-slate-200 dark:hover:bg-slate-700"
              >
                <Mail className="h-4 w-4" />
                发私信
              </button>

              {isLoggedIn && (
                <div className="relative" ref={moreMenuRef}>
                  <button
                    type="button"
                    onClick={() => setMoreMenuOpen((prev) => !prev)}
                    aria-label="更多操作"
                    aria-expanded={moreMenuOpen}
                    className="rounded-lg border border-slate-300 p-1.5 text-slate-600 hover:bg-slate-50 dark:border-slate-600 dark:text-slate-300 dark:hover:bg-slate-800"
                  >
                    <MoreHorizontal className="h-4 w-4" />
                  </button>

                  <div
                    className={cn(
                      'absolute right-0 z-20 mt-1.5 w-36 overflow-hidden rounded-xl border border-slate-200 bg-white py-1 shadow-lg dark:border-slate-700 dark:bg-slate-900',
                      !moreMenuOpen && 'hidden',
                    )}
                  >
                    <button
                      type="button"
                      onClick={() => {
                        setMoreMenuOpen(false);
                        setReportModalOpen(true);
                      }}
                      className="flex w-full items-center gap-2 px-3 py-2 text-left text-sm text-slate-700 hover:bg-slate-50 dark:text-slate-200 dark:hover:bg-slate-800"
                    >
                      <Flag className="h-4 w-4 text-slate-400" />
                      举报用户
                    </button>
                    <BlockUserButton
                      userId={user.id}
                      nickname={user.nickname}
                      blocked={user.blocked}
                      variant="menu-item"
                      onBeforeOpen={() => setMoreMenuOpen(false)}
                    />
                  </div>
                </div>
              )}
            </div>
          )}
        </div>

        {/* 统计（拉黑壳页下全部为 null 时展示占位） */}
        <div className="mt-6 grid grid-cols-3 gap-3 border-t border-slate-100 pt-5 sm:grid-cols-6 dark:border-slate-800">
          {[
            { label: '帖子', value: user.postCount, targetTab: 'posts' as Tab },
            {
              label: '提问',
              value: user.questionCount,
              targetTab: 'questions' as Tab,
            },
            { label: '回答', value: user.answerCount, targetTab: null },
            { label: '获赞', value: user.likeReceivedCount, targetTab: null },
            {
              label: '粉丝',
              value: user.followerCount,
              targetTab: 'followers' as Tab,
            },
            {
              label: '关注',
              value: user.followingCount,
              targetTab: 'following' as Tab,
            },
          ].map((stat) => {
            const clickable = Boolean(stat.targetTab) && !user.blocked;
            return clickable && stat.targetTab ? (
              <button
                key={stat.label}
                type="button"
                onClick={() => switchTab(stat.targetTab!)}
                className="rounded-lg py-1 text-center transition hover:bg-slate-50 dark:hover:bg-slate-800/70"
              >
                <div className="text-lg font-semibold text-slate-900 dark:text-slate-100">
                  {stat.value ?? '—'}
                </div>
                <div className="text-xs text-slate-500 dark:text-slate-400">
                  {stat.label}
                </div>
              </button>
            ) : (
              <div key={stat.label} className="py-1 text-center">
                <div className="text-lg font-semibold text-slate-900 dark:text-slate-100">
                  {stat.value ?? '—'}
                </div>
                <div className="text-xs text-slate-500 dark:text-slate-400">
                  {stat.label}
                </div>
              </div>
            );
          })}
        </div>

        {/* 声望等级进度条（仅未拉黑且有声望数据时展示） */}
        {!user.blocked && user.level !== null && user.reputation !== null && (
          <div className="mt-5 border-t border-slate-100 pt-5 dark:border-slate-800">
            <div className="flex items-center justify-between text-sm">
              <span className="inline-flex items-center gap-1.5 font-medium text-slate-800 dark:text-slate-200">
                <Award className="h-4 w-4 text-amber-500" />
                {user.levelName}
                <span className="text-xs text-slate-400">Lv.{user.level}</span>
              </span>
              <span className="text-xs text-slate-500 dark:text-slate-400">
                {user.nextLevelReputation
                  ? `${user.reputation} / ${user.nextLevelReputation} 声望`
                  : `${user.reputation} 声望 · 已达最高等级`}
              </span>
            </div>
            <div className="mt-2 h-2 overflow-hidden rounded-full bg-slate-100 dark:bg-slate-800">
              <div
                className="h-full rounded-full bg-brand-600 transition-all"
                style={{ width: `${progress}%` }}
                role="progressbar"
                aria-valuenow={progress}
                aria-valuemin={0}
                aria-valuemax={100}
              />
            </div>
          </div>
        )}
      </div>

      {/* 拉黑壳页提示 */}
      {user.blocked ? (
        <div className="mt-6 rounded-xl border border-slate-200 bg-white p-8 text-center dark:border-slate-800 dark:bg-slate-900">
          <ShieldBan className="mx-auto h-10 w-10 text-slate-300 dark:text-slate-600" />
          <h2 className="mt-3 text-base font-semibold text-slate-900 dark:text-slate-100">
            你已拉黑该用户
          </h2>
          <p className="mt-1 text-sm text-slate-500 dark:text-slate-400">
            已隐藏其主页动态、声望明细与徽章墙；解除拉黑后可恢复查看。
          </p>
        </div>
      ) : (
        <>
          {/* Tab */}
          <div
            role="tablist"
            aria-label="用户主页栏目"
            className="mt-6 mb-4 flex items-center gap-1 overflow-x-auto rounded-xl border border-slate-200 bg-white p-1 dark:border-slate-800 dark:bg-slate-900"
          >
            {(
              [
                { value: 'posts', label: '帖子' },
                { value: 'questions', label: '提问' },
                { value: 'reputation', label: '声望明细' },
                { value: 'badges', label: '徽章墙' },
                { value: 'followers', label: '粉丝' },
                { value: 'following', label: '关注' },
              ] as const
            ).map((item) => (
              <button
                key={item.value}
                type="button"
                role="tab"
                aria-selected={tab === item.value}
                onClick={() => switchTab(item.value)}
                className={cn(
                  'shrink-0 rounded-lg px-4 py-1.5 text-sm font-medium transition',
                  tab === item.value
                    ? 'bg-brand-600 text-white'
                    : 'text-slate-600 hover:bg-slate-100 dark:text-slate-300 dark:hover:bg-slate-800',
                )}
              >
                {item.label}
              </button>
            ))}
          </div>

          {/* 帖子 */}
          {tab === 'posts' &&
            (posts.isLoading ? (
              <ListSkeleton rows={3} />
            ) : !posts.data || posts.data.list.length === 0 ? (
              <EmptyState title="还没有发布帖子" />
            ) : (
              <div className="space-y-3">
                {posts.data.list.map((post) => (
                  <PostCard key={post.id} post={post} />
                ))}
                <Pagination
                  page={posts.data.page}
                  pageSize={posts.data.pageSize}
                  total={posts.data.total}
                  onChange={setPage}
                  className="pt-4"
                />
              </div>
            ))}

          {/* 提问 */}
          {tab === 'questions' &&
            (questions.isLoading ? (
              <ListSkeleton rows={3} />
            ) : !questions.data || questions.data.list.length === 0 ? (
              <EmptyState title="还没有发起提问" />
            ) : (
              <div className="space-y-3">
                {questions.data.list.map((question) => (
                  <QuestionCard key={question.id} question={question} />
                ))}
                <Pagination
                  page={questions.data.page}
                  pageSize={questions.data.pageSize}
                  total={questions.data.total}
                  onChange={setPage}
                  className="pt-4"
                />
              </div>
            ))}

          {/* 声望明细 */}
          {tab === 'reputation' &&
            (reputationLogs.isLoading ? (
              <ListSkeleton rows={4} />
            ) : reputationLogs.isError ? (
              <ErrorState
                message={
                  reputationLogs.error instanceof Error
                    ? reputationLogs.error.message
                    : '声望明细加载失败'
                }
                onRetry={() => void reputationLogs.refetch()}
              />
            ) : !reputationLogs.data ||
              reputationLogs.data.list.length === 0 ? (
              <EmptyState title="暂无声望变更记录" />
            ) : (
              <div className="space-y-3">
                <div className="divide-y divide-slate-100 rounded-xl border border-slate-200 bg-white dark:divide-slate-800 dark:border-slate-800 dark:bg-slate-900">
                  {reputationLogs.data.list.map((log) => {
                    const targetHref =
                      log.targetId && log.targetType === 'POST'
                        ? `/posts/${log.targetId}`
                        : log.targetId && log.targetType === 'QUESTION'
                          ? `/questions/${log.targetId}`
                          : null;
                    return (
                      <div
                        key={log.id}
                        className="flex items-center justify-between gap-4 px-4 py-3.5"
                      >
                        <div className="min-w-0 flex-1">
                          <div className="flex flex-wrap items-center gap-2">
                            <span className="text-sm font-medium text-slate-800 dark:text-slate-200">
                              {log.label}
                            </span>
                            {targetHref && (
                              <Link
                                to={targetHref}
                                className="inline-flex items-center gap-0.5 text-xs text-brand-600 hover:underline dark:text-brand-400"
                              >
                                查看详情
                                <ExternalLink className="h-3 w-3" />
                              </Link>
                            )}
                          </div>
                          <time className="mt-0.5 block text-xs text-slate-400">
                            {formatDateTime(log.createdAt)}
                          </time>
                        </div>

                        <span
                          className={cn(
                            'shrink-0 text-sm font-semibold tabular-nums',
                            log.delta >= 0
                              ? 'text-emerald-600 dark:text-emerald-400'
                              : 'text-rose-600 dark:text-rose-400',
                          )}
                        >
                          {log.delta >= 0 ? `+${log.delta}` : log.delta}
                        </span>
                      </div>
                    );
                  })}
                </div>
                <Pagination
                  page={reputationLogs.data.page}
                  pageSize={reputationLogs.data.pageSize}
                  total={reputationLogs.data.total}
                  onChange={setPage}
                  className="pt-4"
                />
              </div>
            ))}

          {/* 徽章墙 */}
          {tab === 'badges' &&
            (badges.isLoading ? (
              <ListSkeleton rows={3} />
            ) : badges.isError ? (
              <ErrorState
                message={
                  badges.error instanceof Error
                    ? badges.error.message
                    : '徽章墙加载失败'
                }
                onRetry={() => void badges.refetch()}
              />
            ) : !badges.data || badges.data.length === 0 ? (
              <EmptyState title="暂无徽章" />
            ) : (
              <BadgeGrid badges={badges.data} />
            ))}

          {/* 粉丝 / 关注列表 */}
          {(tab === 'followers' || tab === 'following') &&
            (() => {
              const relationQuery =
                tab === 'followers' ? followers : following;
              if (relationQuery.isLoading) return <ListSkeleton rows={4} />;
              if (relationQuery.isError) {
                return (
                  <ErrorState
                    message={
                      relationQuery.error instanceof Error
                        ? relationQuery.error.message
                        : '列表加载失败'
                    }
                    onRetry={() => void relationQuery.refetch()}
                  />
                );
              }
              if (!relationQuery.data || relationQuery.data.list.length === 0) {
                return (
                  <EmptyState
                    icon={
                      <Users className="h-10 w-10 text-slate-300 dark:text-slate-600" />
                    }
                    title={tab === 'followers' ? '暂无粉丝' : '还没有关注任何人'}
                  />
                );
              }
              return (
                <div className="space-y-3">
                  {relationQuery.data.list.map((person) => (
                    <Link
                      key={person.id}
                      to={`/users/${person.id}`}
                      className="flex items-center gap-3 rounded-xl border border-slate-200 bg-white p-4 transition hover:border-brand-300 dark:border-slate-800 dark:bg-slate-900 dark:hover:border-brand-700"
                    >
                      <Avatar
                        nickname={person.nickname}
                        avatarUrl={person.avatarUrl}
                        size="md"
                      />
                      <div className="min-w-0 flex-1">
                        <div className="flex items-center gap-2">
                          <span className="truncate text-sm font-semibold text-slate-900 dark:text-slate-100">
                            {person.nickname}
                          </span>
                          <span className="text-xs text-slate-400">
                            @{person.username}
                          </span>
                        </div>
                        {person.bio && (
                          <p className="mt-0.5 truncate text-xs text-slate-500 dark:text-slate-400">
                            {person.bio}
                          </p>
                        )}
                      </div>
                      <span className="shrink-0 text-xs text-slate-400">
                        关注于 {formatDate(person.followedAt)}
                      </span>
                    </Link>
                  ))}
                  <Pagination
                    page={relationQuery.data.page}
                    pageSize={relationQuery.data.pageSize}
                    total={relationQuery.data.total}
                    onChange={setPage}
                    className="pt-4"
                  />
                </div>
              );
            })()}
        </>
      )}

      {/* 发起私信弹窗 */}
      <StartMessageModal
        open={messageModalOpen}
        recipient={{
          id: user.id,
          nickname: user.nickname,
          avatarUrl: user.avatarUrl,
        }}
        onClose={() => setMessageModalOpen(false)}
      />

      {/* 举报用户弹窗 */}
      <ReportModal
        open={reportModalOpen}
        targetType="USER"
        targetId={user.id}
        targetLabel={`${user.nickname} (@${user.username})`}
        onClose={() => setReportModalOpen(false)}
      />
    </div>
  );
}
