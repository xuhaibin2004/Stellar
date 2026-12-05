import { useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { Award, Calendar, Settings } from 'lucide-react';
import { getUserProfile } from '@/api/user';
import { listPosts } from '@/api/post';
import { listQuestions } from '@/api/question';
import { PostCard } from '@/components/content/PostCard';
import { QuestionCard } from '@/components/content/QuestionCard';
import { Avatar } from '@/components/content/PostCard';
import { DetailSkeleton, ErrorState, ListSkeleton } from '@/components/common/LoadingSkeleton';
import { EmptyState } from '@/components/common/EmptyState';
import { Pagination } from '@/components/content/Pagination';
import { useAuthStore } from '@/stores/authStore';
import { formatDate } from '@/utils/format';
import { cn } from '@/utils/cn';

type Tab = 'posts' | 'questions';

const ROLE_LABEL: Record<string, string> = {
  USER: '成员',
  MODERATOR: '版主',
  ADMIN: '管理员',
};

/** 公开个人主页：/users/:id */
export function UserProfilePage() {
  const { id = '' } = useParams();
  const currentUser = useAuthStore((state) => state.user);
  const isSelf = Boolean(currentUser && currentUser.id === id);
  const [tab, setTab] = useState<Tab>('posts');
  const [page, setPage] = useState(1);

  const profile = useQuery({
    queryKey: ['user-profile', id],
    queryFn: () => getUserProfile(id),
    enabled: Boolean(id),
  });

  const posts = useQuery({
    queryKey: ['user-posts', id, page],
    queryFn: () => listPosts({ authorId: id, page, pageSize: 10 }),
    enabled: tab === 'posts' && Boolean(id),
  });

  const questions = useQuery({
    queryKey: ['user-questions', id, page],
    queryFn: () => listQuestions({ authorId: id, page, pageSize: 10 }),
    enabled: tab === 'questions' && Boolean(id),
  });

  if (profile.isLoading) return <DetailSkeleton />;
  if (profile.isError || !profile.data) {
    return (
      <ErrorState
        message={profile.error instanceof Error ? profile.error.message : '用户不存在'}
        onRetry={() => void profile.refetch()}
      />
    );
  }

  const user = profile.data;
  const active = tab === 'posts' ? posts : questions;

  // 声望等级进度
  const progress =
    user.nextLevelReputation && user.nextLevelReputation > 0
      ? Math.min(100, Math.round((user.reputation / user.nextLevelReputation) * 100))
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

          {isSelf && (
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
          )}
        </div>

        {/* 统计 */}
        <div className="mt-6 grid grid-cols-3 gap-3 border-t border-slate-100 pt-5 sm:grid-cols-6 dark:border-slate-800">
          {[
            { label: '帖子', value: user.postCount },
            { label: '提问', value: user.questionCount },
            { label: '回答', value: user.answerCount },
            { label: '获赞', value: user.likeReceivedCount },
            { label: '粉丝', value: user.followerCount },
            { label: '关注', value: user.followingCount },
          ].map((stat) => (
            <div key={stat.label} className="text-center">
              <div className="text-lg font-semibold text-slate-900 dark:text-slate-100">
                {stat.value}
              </div>
              <div className="text-xs text-slate-500 dark:text-slate-400">
                {stat.label}
              </div>
            </div>
          ))}
        </div>

        {/* 声望等级进度条 */}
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
      </div>

      {/* Tab */}
      <div className="mt-6 mb-4 flex items-center gap-1 rounded-xl border border-slate-200 bg-white p-1 dark:border-slate-800 dark:bg-slate-900">
        {(
          [
            { value: 'posts', label: '帖子' },
            { value: 'questions', label: '提问' },
          ] as const
        ).map((item) => (
          <button
            key={item.value}
            type="button"
            onClick={() => {
              setTab(item.value);
              setPage(1);
            }}
            className={cn(
              'rounded-lg px-4 py-1.5 text-sm font-medium transition',
              tab === item.value
                ? 'bg-brand-600 text-white'
                : 'text-slate-600 hover:bg-slate-100 dark:text-slate-300 dark:hover:bg-slate-800',
            )}
          >
            {item.label}
          </button>
        ))}
      </div>

      {active.isLoading ? (
        <ListSkeleton rows={3} />
      ) : !active.data || active.data.list.length === 0 ? (
        <EmptyState
          title={tab === 'posts' ? '还没有发布帖子' : '还没有发起提问'}
        />
      ) : (
        <div className="space-y-3">
          {tab === 'posts'
            ? (posts.data?.list ?? []).map((post) => (
                <PostCard key={post.id} post={post} />
              ))
            : (questions.data?.list ?? []).map((question) => (
                <QuestionCard key={question.id} question={question} />
              ))}
          {active.data && (
            <Pagination
              page={active.data.page}
              pageSize={active.data.pageSize}
              total={active.data.total}
              onChange={setPage}
              className="pt-4"
            />
          )}
        </div>
      )}
    </div>
  );
}
