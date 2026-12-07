import { useEffect, useState } from 'react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  AlertTriangle,
  CheckCircle2,
  Edit,
  Eye,
  Flag,
  Lock,
  MessageSquare,
  Pin,
  Scale,
  Star,
  Trash2,
} from 'lucide-react';
import {
  acceptAnswer,
  createAnswer,
  deleteAnswer,
  deleteQuestion,
  downvoteAnswer,
  getQuestion,
  listAnswers,
  undownvoteAnswer,
  unupvoteAnswer,
  updateAnswer,
  upvoteAnswer,
} from '@/api/question';
import { MarkdownViewer } from '@/components/markdown/MarkdownViewer';
import { MarkdownEditor } from '@/components/markdown/MarkdownEditor';
import { CommentSection } from '@/components/comment/CommentSection';
import { VoteControl } from '@/components/content/VoteControl';
import { TagBadge } from '@/components/content/TagBadge';
import { StatusBadge } from '@/components/content/StatusBadge';
import { Avatar } from '@/components/content/PostCard';
import { ConfirmDialog } from '@/components/common/ConfirmDialog';
import { ReportModal } from '@/components/report/ReportModal';
import { CreateAppealModal } from '@/components/appeal/CreateAppealModal';
import { QuickModerationMenu } from '@/components/admin/QuickModerationMenu';
import { DetailSkeleton, ErrorState, ListSkeleton } from '@/components/common/LoadingSkeleton';
import { EmptyState } from '@/components/common/EmptyState';
import { Pagination } from '@/components/content/Pagination';
import { useAuthStore } from '@/stores/authStore';
import type { AnswerView } from '@/types/content';
import { formatDateTime, isDifferentTime } from '@/utils/format';
import { cn } from '@/utils/cn';
import { toast } from 'sonner';

type AnswerSort = 'default' | 'oldest' | 'newest';

/** 单条回答。 */
function AnswerItem({
  answer,
  questionId,
  canAccept,
  locked,
  highlight,
  focusCommentId,
}: {
  answer: AnswerView;
  questionId: string;
  canAccept: boolean;
  locked: boolean;
  highlight: boolean;
  focusCommentId: string | null;
}) {
  const queryClient = useQueryClient();
  const currentUser = useAuthStore((state) => state.user);
  const isLoggedIn = Boolean(useAuthStore((state) => state.accessToken));
  const isAuthor = currentUser?.id === answer.author.id;
  const [editing, setEditing] = useState(false);
  const [draft, setDraft] = useState(answer.contentMarkdown);
  const [deleteOpen, setDeleteOpen] = useState(false);
  const [reportOpen, setReportOpen] = useState(false);
  const [commentsOpen, setCommentsOpen] = useState(Boolean(focusCommentId));

  const invalidate = () => {
    void queryClient.invalidateQueries({ queryKey: ['answers', questionId] });
    void queryClient.invalidateQueries({ queryKey: ['question', questionId] });
  };

  const vote = useMutation({
    mutationFn: (direction: 'UP' | 'DOWN') => {
      if (direction === 'UP') {
        return answer.myVote === 'UP'
          ? unupvoteAnswer(answer.id)
          : upvoteAnswer(answer.id);
      }
      return answer.myVote === 'DOWN'
        ? undownvoteAnswer(answer.id)
        : downvoteAnswer(answer.id);
    },
    onSuccess: () => invalidate(),
    onError: (error: Error) => toast.error(error.message || '投票失败'),
  });

  const accept = useMutation({
    mutationFn: () => acceptAnswer(answer.id),
    onSuccess: () => {
      toast.success('已采纳该回答');
      invalidate();
    },
    onError: (error: Error) => toast.error(error.message || '采纳失败'),
  });

  const edit = useMutation({
    mutationFn: () => updateAnswer(answer.id, { contentMarkdown: draft }),
    onSuccess: () => {
      setEditing(false);
      toast.success('回答已更新');
      invalidate();
    },
    onError: (error: Error) => toast.error(error.message || '更新失败'),
  });

  const remove = useMutation({
    mutationFn: () => deleteAnswer(answer.id),
    onSuccess: () => {
      setDeleteOpen(false);
      toast.success('回答已删除');
      invalidate();
    },
    onError: (error: Error) => toast.error(error.message || '删除失败'),
  });

  // 深度链接：?answerComment=:id 自动展开评论区并定位
  useEffect(() => {
    if (!focusCommentId) return;
    setCommentsOpen(true);
    const timer = window.setTimeout(() => {
      const el = document.getElementById(`comment-${focusCommentId}`);
      if (el) {
        el.scrollIntoView({ behavior: 'smooth', block: 'center' });
        el.classList.add('anchor-highlight');
      }
    }, 600);
    return () => window.clearTimeout(timer);
  }, [focusCommentId]);

  return (
    <article
      id={`answer-${answer.id}`}
      className={cn(
        'rounded-xl border bg-white p-5 transition dark:bg-slate-900',
        answer.isAccepted
          ? 'border-emerald-300 dark:border-emerald-800'
          : 'border-slate-200 dark:border-slate-800',
        highlight && 'anchor-highlight',
      )}
    >
      {/* 已采纳标记 */}
      {answer.isAccepted && (
        <div className="mb-3 inline-flex items-center gap-1.5 rounded-full bg-emerald-50 px-3 py-1 text-xs font-medium text-emerald-700 dark:bg-emerald-950/50 dark:text-emerald-300">
          <CheckCircle2 className="h-3.5 w-3.5" />
          已采纳的回答
        </div>
      )}

      {/* 状态横幅（本人待审 / 驳回） */}
      {isAuthor && answer.status !== 'PUBLISHED' && (
        <div className="mb-3 rounded-lg border border-amber-200 bg-amber-50 p-3 dark:border-amber-900/50 dark:bg-amber-950/30">
          <StatusBadge status={answer.status} />
          {answer.reviewNote && (
            <p className="mt-2 flex items-start gap-1.5 text-sm text-rose-700 dark:text-rose-300">
              <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0" />
              审核未通过原因：{answer.reviewNote}
            </p>
          )}
        </div>
      )}

      {/* 作者行 */}
      <div className="flex items-center gap-2.5 text-sm">
        <Link to={`/users/${answer.author.id}`}>
          <Avatar
            nickname={answer.author.nickname}
            avatarUrl={answer.author.avatarUrl}
          />
        </Link>
        <Link
          to={`/users/${answer.author.id}`}
          className="font-medium text-slate-800 hover:text-brand-600 dark:text-slate-200"
        >
          {answer.author.nickname}
        </Link>
        <time dateTime={answer.createdAt} className="text-xs text-slate-400">
          {formatDateTime(answer.createdAt)}
        </time>
        {isDifferentTime(answer.lastEditedAt, answer.createdAt) && (
          <time dateTime={answer.lastEditedAt!} className="text-xs text-slate-400">
            编辑于 {formatDateTime(answer.lastEditedAt)}
          </time>
        )}
      </div>

      {/* 正文 / 编辑态 */}
      {editing ? (
        <div className="mt-4">
          <MarkdownEditor value={draft} onChange={setDraft} />
          <div className="mt-3 flex justify-end gap-2">
            <button
              type="button"
              onClick={() => {
                setEditing(false);
                setDraft(answer.contentMarkdown);
              }}
              className="rounded-lg border border-slate-300 px-3 py-1.5 text-sm text-slate-700 dark:border-slate-700 dark:text-slate-200"
            >
              取消
            </button>
            <button
              type="button"
              onClick={() => edit.mutate()}
              disabled={edit.isPending || !draft.trim()}
              className="rounded-lg bg-brand-600 px-4 py-1.5 text-sm font-medium text-white hover:bg-brand-700 disabled:opacity-50"
            >
              {edit.isPending ? '保存中…' : '保存'}
            </button>
          </div>
        </div>
      ) : (
        <div className="mt-4">
          <MarkdownViewer content={answer.contentMarkdown} />
        </div>
      )}

      {/* 操作栏 */}
      <div className="mt-4 flex flex-wrap items-center gap-3 border-t border-slate-100 pt-3 dark:border-slate-800">
        <VoteControl
          myVote={answer.myVote}
          upvoteCount={answer.upvoteCount}
          downvoteCount={answer.downvoteCount}
          score={answer.score}
          onVote={(direction) => vote.mutate(direction)}
          disabled={!isLoggedIn || vote.isPending}
        />

        <button
          type="button"
          onClick={() => setCommentsOpen((prev) => !prev)}
          className="inline-flex items-center gap-1 text-sm text-slate-500 hover:text-slate-800 dark:text-slate-400"
        >
          <MessageSquare className="h-4 w-4" />
          {answer.commentCount}
        </button>

        {canAccept && !answer.isAccepted && (
          <button
            type="button"
            onClick={() => accept.mutate()}
            disabled={accept.isPending}
            className="inline-flex items-center gap-1 rounded-lg border border-emerald-300 px-3 py-1 text-sm font-medium text-emerald-700 hover:bg-emerald-50 disabled:opacity-50 dark:border-emerald-800 dark:text-emerald-300 dark:hover:bg-emerald-950/40"
          >
            <CheckCircle2 className="h-4 w-4" />
            采纳
          </button>
        )}

        <div className="ml-auto flex flex-wrap items-center gap-2">
          {isLoggedIn && !isAuthor && (
            <button
              type="button"
              onClick={() => setReportOpen(true)}
              className="inline-flex items-center gap-1 text-sm text-slate-400 hover:text-rose-600"
            >
              <Flag className="h-4 w-4" />
              举报
            </button>
          )}

          <QuickModerationMenu
            targetType="ANSWER"
            targetId={answer.id}
            authorRole={answer.author.role}
            isHidden={answer.status === 'HIDDEN'}
            compact
            onCompleted={() => invalidate()}
          />

          {isAuthor && !editing && (
            <>
              <button
                type="button"
                onClick={() => setEditing(true)}
                className="inline-flex items-center gap-1 text-sm text-slate-500 hover:text-slate-800 dark:text-slate-400"
              >
                <Edit className="h-4 w-4" />
                编辑
              </button>
              <button
                type="button"
                onClick={() => setDeleteOpen(true)}
                className="inline-flex items-center gap-1 text-sm text-slate-400 hover:text-rose-600"
              >
                <Trash2 className="h-4 w-4" />
                删除
              </button>
            </>
          )}
        </div>
      </div>

      {/* 回答评论区 */}
      {commentsOpen && (
        <div className="mt-2 border-t border-slate-100 pt-2 dark:border-slate-800">
          <CommentSection
            targetType="answer"
            targetId={answer.id}
            locked={locked}
            highlightId={focusCommentId}
          />
        </div>
      )}

      <ConfirmDialog
        open={deleteOpen}
        title="删除回答"
        description="删除后不可恢复，确定要删除这条回答吗？"
        confirmText="删除"
        danger
        loading={remove.isPending}
        onConfirm={() => remove.mutate()}
        onCancel={() => setDeleteOpen(false)}
      />

      <ReportModal
        open={reportOpen}
        targetType="ANSWER"
        targetId={answer.id}
        targetLabel={answer.contentMarkdown.slice(0, 80)}
        onClose={() => setReportOpen(false)}
      />
    </article>
  );
}

/** 问题详情页：/questions/:id（支持 #answer-:id、?questionComment、?answerComment）。 */
export function QuestionDetailPage() {
  const { id = '' } = useParams();
  const [searchParams] = useSearchParams();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const currentUser = useAuthStore((state) => state.user);
  const isLoggedIn = Boolean(useAuthStore((state) => state.accessToken));

  const [sort, setSort] = useState<AnswerSort>('default');
  const [page, setPage] = useState(1);
  const [answerDraft, setAnswerDraft] = useState('');
  const [deleteOpen, setDeleteOpen] = useState(false);
  const [reportQuestionOpen, setReportQuestionOpen] = useState(false);
  const [appealQuestionOpen, setAppealQuestionOpen] = useState(false);
  const [highlightAnswerId, setHighlightAnswerId] = useState<string | null>(null);

  const questionCommentId = searchParams.get('questionComment');
  const answerCommentId = searchParams.get('answerComment');

  const detail = useQuery({
    queryKey: ['question', id],
    queryFn: () => getQuestion(id),
    enabled: Boolean(id),
  });

  const answers = useQuery({
    queryKey: ['answers', id, sort, page],
    queryFn: () => listAnswers(id, page, 10, sort),
    enabled: Boolean(id),
  });

  const question = detail.data;
  const isAuthor = Boolean(question && currentUser?.id === question.author.id);

  // #answer-:id 锚点定位 + 高亮
  useEffect(() => {
    const hash = window.location.hash;
    if (!hash.startsWith('#answer-')) return;
    const answerId = hash.replace('#answer-', '');
    setHighlightAnswerId(answerId);

    const timer = window.setTimeout(() => {
      const el = document.getElementById(`answer-${answerId}`);
      if (el) el.scrollIntoView({ behavior: 'smooth', block: 'center' });
    }, 600);
    return () => window.clearTimeout(timer);
  }, [id, answers.data]);

  // ?questionComment=:id 展开问题评论区并定位
  useEffect(() => {
    if (!questionCommentId) return;
    const timer = window.setTimeout(() => {
      const el = document.getElementById(`comment-${questionCommentId}`);
      if (el) {
        el.scrollIntoView({ behavior: 'smooth', block: 'center' });
        el.classList.add('anchor-highlight');
      }
    }, 600);
    return () => window.clearTimeout(timer);
  }, [questionCommentId, detail.data]);

  const submitAnswer = useMutation({
    mutationFn: () => createAnswer(id, { contentMarkdown: answerDraft }),
    onSuccess: () => {
      setAnswerDraft('');
      toast.success('回答已发布');
      void queryClient.invalidateQueries({ queryKey: ['answers', id] });
      void queryClient.invalidateQueries({ queryKey: ['question', id] });
    },
    onError: (error: Error) => toast.error(error.message || '提交失败'),
  });

  const remove = useMutation({
    mutationFn: () => deleteQuestion(id),
    onSuccess: () => {
      toast.success('问题已删除');
      navigate('/me/content', { replace: true });
    },
    onError: (error: Error) => toast.error(error.message || '删除失败'),
  });

  if (detail.isLoading) return <DetailSkeleton />;
  if (detail.isError || !question) {
    return (
      <ErrorState
        message={
          detail.error instanceof Error ? detail.error.message : '问题不存在或已删除'
        }
        onRetry={() => void detail.refetch()}
      />
    );
  }

  // 采纳权限：仅提问者且问题未锁定
  const canAccept = isAuthor && !question.isLocked;

  return (
    <div className="mx-auto max-w-4xl">
      {/* 状态横幅 */}
      {isAuthor && question.status !== 'PUBLISHED' && (
        <div
          className={cn(
            'mb-4 rounded-xl border p-4',
            question.status === 'REJECTED'
              ? 'border-rose-200 bg-rose-50 dark:border-rose-900/50 dark:bg-rose-950/30'
              : 'border-amber-200 bg-amber-50 dark:border-amber-900/50 dark:bg-amber-950/30',
          )}
        >
          <StatusBadge status={question.status} />
          {question.status === 'REJECTED' && question.reviewNote && (
            <p className="mt-2 flex items-start gap-1.5 text-sm text-rose-700 dark:text-rose-300">
              <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0" />
              审核未通过原因：{question.reviewNote}
            </p>
          )}
        </div>
      )}

      {/* 问题主体 */}
      <article className="rounded-xl border border-slate-200 bg-white p-6 dark:border-slate-800 dark:bg-slate-900">
        <div className="mb-3 flex flex-wrap items-center gap-2">
          {question.isSolved && (
            <span className="inline-flex items-center gap-1 rounded-full bg-emerald-50 px-2.5 py-0.5 text-xs font-medium text-emerald-700 dark:bg-emerald-950/50 dark:text-emerald-300">
              <CheckCircle2 className="h-3 w-3" />
              已解决
            </span>
          )}
          {question.isPinned && (
            <span className="inline-flex items-center gap-1 rounded-full bg-brand-50 px-2 py-0.5 text-xs font-medium text-brand-700 dark:bg-brand-950/60 dark:text-brand-300">
              <Pin className="h-3 w-3" />
              置顶
            </span>
          )}
          {question.isFeatured && (
            <span className="inline-flex items-center gap-1 rounded-full bg-amber-50 px-2 py-0.5 text-xs font-medium text-amber-700 dark:bg-amber-950/60 dark:text-amber-300">
              <Star className="h-3 w-3" />
              加精
            </span>
          )}
          {question.isLocked && (
            <span className="inline-flex items-center gap-1 rounded-full bg-slate-100 px-2 py-0.5 text-xs font-medium text-slate-500 dark:bg-slate-800 dark:text-slate-400">
              <Lock className="h-3 w-3" />
              已锁定
            </span>
          )}
          {question.board && (
            <Link
              to={`/boards/${question.board.slug}`}
              className="text-xs text-brand-600 hover:underline dark:text-brand-400"
            >
              {question.board.name}
            </Link>
          )}
        </div>

        <h1 className="text-2xl font-bold leading-snug text-slate-900 dark:text-slate-100">
          {question.title}
        </h1>

        <div className="mt-4 flex flex-wrap items-center gap-3 text-sm">
          <Link
            to={`/users/${question.author.id}`}
            className="flex items-center gap-2 hover:text-brand-600"
          >
            <Avatar
              nickname={question.author.nickname}
              avatarUrl={question.author.avatarUrl}
              size="md"
            />
            <span className="font-medium text-slate-800 dark:text-slate-200">
              {question.author.nickname}
            </span>
          </Link>
          <time dateTime={question.createdAt} className="text-slate-400">
            提问于 {formatDateTime(question.createdAt)}
          </time>
          {isDifferentTime(question.lastEditedAt, question.createdAt) && (
            <time dateTime={question.lastEditedAt!} className="text-slate-400">
              编辑于 {formatDateTime(question.lastEditedAt)}
            </time>
          )}
          <span className="ml-auto inline-flex items-center gap-1 text-slate-400">
            <Eye className="h-4 w-4" />
            {question.viewCount}
          </span>
        </div>

        {question.tags.length > 0 && (
          <div className="mt-4 flex flex-wrap gap-1.5">
            {question.tags.map((tag) => (
              <TagBadge key={tag.id} id={tag.id} name={tag.name} />
            ))}
          </div>
        )}

        <div className="mt-6 border-t border-slate-100 pt-6 dark:border-slate-800">
          <MarkdownViewer content={question.contentMarkdown} />
        </div>

        <div className="mt-6 flex flex-wrap justify-end gap-2 border-t border-slate-100 pt-4 dark:border-slate-800">
          {!isAuthor && isLoggedIn && (
            <button
              type="button"
              onClick={() => setReportQuestionOpen(true)}
              className="inline-flex items-center gap-1.5 rounded-lg border border-slate-200 px-3 py-1.5 text-sm text-slate-600 hover:bg-slate-50 hover:text-rose-600 dark:border-slate-700 dark:text-slate-300 dark:hover:bg-slate-800"
            >
              <Flag className="h-4 w-4" />
              举报问题
            </button>
          )}
          <QuickModerationMenu
            targetType="QUESTION"
            targetId={question.id}
            authorRole={question.author.role}
            isPinned={question.isPinned}
            isFeatured={question.isFeatured}
            isLocked={question.isLocked}
            isHidden={question.status === 'HIDDEN'}
            onCompleted={(action) => {
              if (action === 'DELETE' || action === 'HIDE') {
                navigate('/questions', { replace: true });
                return;
              }
              void queryClient.invalidateQueries({
                queryKey: ['question', id],
              });
            }}
          />
          {isAuthor && (
            <>
              {question.status === 'REJECTED' && (
                <button
                  type="button"
                  onClick={() => setAppealQuestionOpen(true)}
                  className="inline-flex items-center gap-1.5 rounded-lg border border-rose-300 bg-rose-50 px-3 py-1.5 text-sm font-medium text-rose-700 hover:bg-rose-100 dark:border-rose-800 dark:bg-rose-950/30 dark:text-rose-300"
                >
                  <Scale className="h-4 w-4" />
                  去申诉
                </button>
              )}
              <Link
                to={`/questions/${question.id}/edit`}
                className="inline-flex items-center gap-1.5 rounded-lg border border-slate-200 px-3 py-1.5 text-sm text-slate-600 hover:bg-slate-50 dark:border-slate-700 dark:text-slate-300 dark:hover:bg-slate-800"
              >
                <Edit className="h-4 w-4" />
                编辑
              </Link>
              <button
                type="button"
                onClick={() => setDeleteOpen(true)}
                className="inline-flex items-center gap-1.5 rounded-lg border border-slate-200 px-3 py-1.5 text-sm text-rose-600 hover:bg-rose-50 dark:border-slate-700 dark:hover:bg-rose-950/40"
              >
                <Trash2 className="h-4 w-4" />
                删除
              </button>
            </>
          )}
        </div>
      </article>

      {/* 问题评论区 */}
      <CommentSection
        targetType="question"
        targetId={id}
        locked={question.isLocked}
        highlightId={questionCommentId}
      />

      {/* 回答区 */}
      <section className="mt-8">
        <div className="mb-4 flex items-center justify-between">
          <h2 className="text-base font-semibold text-slate-900 dark:text-slate-100">
            {answers.data?.total ?? 0} 个回答
          </h2>
          <div className="flex items-center gap-1 rounded-lg bg-slate-100 p-0.5 dark:bg-slate-800">
            {(
              [
                { value: 'default', label: '默认' },
                { value: 'newest', label: '最新' },
                { value: 'oldest', label: '最早' },
              ] as const
            ).map((option) => (
              <button
                key={option.value}
                type="button"
                onClick={() => {
                  setSort(option.value);
                  setPage(1);
                }}
                className={cn(
                  'rounded-md px-2.5 py-1 text-xs font-medium transition',
                  sort === option.value
                    ? 'bg-white text-slate-900 shadow-xs dark:bg-slate-900 dark:text-slate-100'
                    : 'text-slate-500 dark:text-slate-400',
                )}
              >
                {option.label}
              </button>
            ))}
          </div>
        </div>

        {answers.isLoading ? (
          <ListSkeleton rows={2} />
        ) : !answers.data || answers.data.list.length === 0 ? (
          <EmptyState
            title="还没有回答"
            description="成为第一个回答的人"
            className="py-10"
          />
        ) : (
          <div className="space-y-3">
            {answers.data.list.map((answer) => (
              <AnswerItem
                key={answer.id}
                answer={answer}
                questionId={id}
                canAccept={canAccept}
                locked={question.isLocked}
                highlight={highlightAnswerId === answer.id}
                focusCommentId={answerCommentId}
              />
            ))}
            <Pagination
              page={answers.data.page}
              pageSize={answers.data.pageSize}
              total={answers.data.total}
              onChange={setPage}
              className="pt-4"
            />
          </div>
        )}
      </section>

      {/* 提交回答 */}
      <section className="mt-8">
        <h2 className="mb-3 text-base font-semibold text-slate-900 dark:text-slate-100">
          撰写回答
        </h2>
        {question.isLocked ? (
          <div className="flex items-center gap-2 rounded-lg border border-slate-200 bg-slate-50 px-4 py-3 text-sm text-slate-500 dark:border-slate-700 dark:bg-slate-800/50 dark:text-slate-400">
            <Lock className="h-4 w-4" />
            该问题已被锁定，暂不允许新增回答
          </div>
        ) : !isLoggedIn ? (
          <div className="rounded-lg border border-dashed border-slate-300 px-4 py-6 text-center text-sm text-slate-500 dark:border-slate-700 dark:text-slate-400">
            <Link to="/login" className="text-brand-600 hover:underline dark:text-brand-400">
              登录
            </Link>
            后参与回答
          </div>
        ) : (
          <>
            <MarkdownEditor value={answerDraft} onChange={setAnswerDraft} />
            <div className="mt-3 flex justify-end">
              <button
                type="button"
                onClick={() => submitAnswer.mutate()}
                disabled={submitAnswer.isPending || !answerDraft.trim()}
                className="rounded-lg bg-brand-600 px-5 py-2 text-sm font-medium text-white transition hover:bg-brand-700 disabled:cursor-not-allowed disabled:opacity-50"
              >
                {submitAnswer.isPending ? '提交中…' : '提交回答'}
              </button>
            </div>
          </>
        )}
      </section>

      <ConfirmDialog
        open={deleteOpen}
        title="删除问题"
        description="删除后不可恢复，确定要删除这个问题吗？"
        confirmText="删除"
        danger
        loading={remove.isPending}
        onConfirm={() => remove.mutate()}
        onCancel={() => setDeleteOpen(false)}
      />

      <ReportModal
        open={reportQuestionOpen}
        targetType="QUESTION"
        targetId={question.id}
        targetLabel={question.title}
        onClose={() => setReportQuestionOpen(false)}
      />

      <CreateAppealModal
        open={appealQuestionOpen}
        initialValues={{
          appealType: 'CONTENT_REJECT',
          targetType: 'QUESTION',
          targetId: question.id,
        }}
        onClose={() => setAppealQuestionOpen(false)}
      />
    </div>
  );
}
