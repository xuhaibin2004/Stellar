import {
  useEffect,
  useLayoutEffect,
  useMemo,
  useRef,
  useState,
} from 'react';
import { createPortal } from 'react-dom';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  ArrowLeft,
  EyeOff,
  Loader2,
  Mail,
  Send,
  X,
} from 'lucide-react';
import {
  deleteMessageForMe,
  getConversationMessages,
  hideConversation,
  listConversations,
  markConversationRead,
  recallMessage,
  sendMessage,
} from '@/api/message';
import { Avatar } from '@/components/content/PostCard';
import { ConfirmDialog } from '@/components/common/ConfirmDialog';
import { EmptyState } from '@/components/common/EmptyState';
import { ErrorState, ListSkeleton } from '@/components/common/LoadingSkeleton';
import { Pagination } from '@/components/content/Pagination';
import { MessageBubble } from '@/components/message/MessageBubble';
import { ReportModal } from '@/components/report/ReportModal';
import { useAuthStore } from '@/stores/authStore';
import { useRealtimeStore } from '@/stores/realtimeStore';
import { ApiError, ErrorCode, type Id, type PageResult } from '@/types/api';
import type {
  ConversationDetail,
  ConversationItem,
  MessageView,
} from '@/types/message';
import { formatRelative } from '@/utils/format';
import { cn } from '@/utils/cn';
import { toast } from 'sonner';

const MAX_MESSAGE_LENGTH = 1000;
const RECALL_WINDOW_MS = 120_000;

function formatConversationPreview(conv: ConversationItem): string {
  if (conv.lastMessageStatus === 'RECALLED') return '该消息已撤回';
  if (conv.lastMessageStatus === 'DELETED') return '该消息已被删除';
  if (!conv.lastMessagePreview) return '暂无可见消息';
  return conv.lastMessagePreview;
}

/** 1v1 私信会话中心：/messages 与 /messages/:conversationId（需登录）。 */
export function MessagesPage() {
  const { conversationId = '' } = useParams();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const currentUser = useAuthStore((state) => state.user);
  const setActiveConversationId = useRealtimeStore(
    (state) => state.setActiveConversationId,
  );
  const setMessageUnread = useRealtimeStore((state) => state.setMessageUnread);

  const [convPage, setConvPage] = useState(1);
  const [draft, setDraft] = useState('');
  const [sendError, setSendError] = useState<string | null>(null);
  const [loadingOlder, setLoadingOlder] = useState(false);
  const [nowMs, setNowMs] = useState(() => Date.now());
  const [pendingDeleteMsg, setPendingDeleteMsg] = useState<MessageView | null>(
    null,
  );
  const [pendingReportMsg, setPendingReportMsg] = useState<MessageView | null>(
    null,
  );
  const [pendingHideConv, setPendingHideConv] =
    useState<ConversationItem | null>(null);
  const [clearHistoryOnHide, setClearHistoryOnHide] = useState(true);

  const scrollRef = useRef<HTMLDivElement | null>(null);
  const scrollAdjustRef = useRef<{
    mode: 'bottom' | 'preserve' | 'none';
    prevHeight: number;
    prevTop: number;
  }>({ mode: 'bottom', prevHeight: 0, prevTop: 0 });
  const markedReadRef = useRef<string | null>(null);

  // 同步当前激活会话 ID 给全局 SSE 引擎
  useEffect(() => {
    setActiveConversationId(conversationId || null);
    return () => {
      setActiveConversationId(null);
    };
  }, [conversationId, setActiveConversationId]);

  // 切换会话时重置草稿与错误提示
  useEffect(() => {
    setDraft('');
    setSendError(null);
    markedReadRef.current = null;
    scrollAdjustRef.current = { mode: 'bottom', prevHeight: 0, prevTop: 0 };
  }, [conversationId]);

  const conversationsQuery = useQuery({
    queryKey: ['conversations', convPage],
    queryFn: () => listConversations(convPage, 10),
  });

  const detailQuery = useQuery({
    queryKey: ['conversation-messages', conversationId],
    queryFn: async () => {
      const detail = await getConversationMessages(conversationId, undefined, 30);
      return {
        ...detail,
        // 后端倒序返回，转为正序（底部最新）
        messages: [...detail.messages].reverse(),
      };
    },
    enabled: Boolean(conversationId),
  });

  const messages = useMemo(
    () => detailQuery.data?.messages ?? [],
    [detailQuery.data?.messages],
  );
  const activeConversation = detailQuery.data?.conversation;

  // 打开会话且有未读时自动标已读
  useEffect(() => {
    if (!conversationId || !activeConversation) return;
    if (activeConversation.unreadCount <= 0) return;
    if (markedReadRef.current === conversationId) return;
    markedReadRef.current = conversationId;

    void markConversationRead(conversationId)
      .then((res) => {
        setMessageUnread(res.unreadCount);
        queryClient.setQueriesData<PageResult<ConversationItem>>(
          { queryKey: ['conversations'] },
          (old) => {
            if (!old) return old;
            return {
              ...old,
              list: old.list.map((c) =>
                c.id === conversationId ? { ...c, unreadCount: 0 } : c,
              ),
            };
          },
        );
      })
      .catch(() => {
        markedReadRef.current = null;
      });
  }, [conversationId, activeConversation, queryClient, setMessageUnread]);

  // 2 分钟撤回窗口动态刷新：计算最近一条可撤回消息的到期时间
  useEffect(() => {
    if (!currentUser || messages.length === 0) return;
    const now = Date.now();
    let nextExpiry = Number.POSITIVE_INFINITY;
    for (const m of messages) {
      if (
        m.senderId === currentUser.id &&
        m.status === 'NORMAL' &&
        !m.isRecalled
      ) {
        const created = Date.parse(m.createdAt);
        if (!Number.isNaN(created)) {
          const remaining = created + RECALL_WINDOW_MS - now;
          if (remaining > 0 && remaining < nextExpiry) {
            nextExpiry = remaining;
          }
        }
      }
    }
    if (!Number.isFinite(nextExpiry)) return;
    const timer = window.setTimeout(() => {
      setNowMs(Date.now());
    }, nextExpiry + 50);
    return () => window.clearTimeout(timer);
  }, [messages, currentUser, nowMs]);

  // 滚动位置维护（初次进会话 / 新消息回底；加载历史消息保持视口）
  useLayoutEffect(() => {
    const el = scrollRef.current;
    if (!el || messages.length === 0) return;
    const { mode, prevHeight, prevTop } = scrollAdjustRef.current;
    if (mode === 'preserve') {
      el.scrollTop = el.scrollHeight - prevHeight + prevTop;
      scrollAdjustRef.current.mode = 'none';
    } else if (mode === 'bottom') {
      el.scrollTop = el.scrollHeight;
      scrollAdjustRef.current.mode = 'none';
    }
  }, [messages]);

  const handleLoadOlder = async () => {
    const nextBeforeId = detailQuery.data?.nextBeforeId;
    if (!conversationId || !nextBeforeId || loadingOlder) return;

    const el = scrollRef.current;
    scrollAdjustRef.current = {
      mode: 'preserve',
      prevHeight: el?.scrollHeight ?? 0,
      prevTop: el?.scrollTop ?? 0,
    };

    setLoadingOlder(true);
    try {
      const older = await getConversationMessages(conversationId, nextBeforeId, 30);
      const olderAsc = [...older.messages].reverse();
      queryClient.setQueryData<ConversationDetail>(
        ['conversation-messages', conversationId],
        (prev) => {
          if (!prev) return prev;
          const seen = new Set(prev.messages.map((m) => m.id));
          const uniqueOlder = olderAsc.filter((m) => !seen.has(m.id));
          return {
            ...prev,
            messages: [...uniqueOlder, ...prev.messages],
            hasMore: older.hasMore,
            nextBeforeId: older.nextBeforeId,
          };
        },
      );
    } catch (error) {
      toast.error(error instanceof Error ? error.message : '加载历史消息失败');
    } finally {
      setLoadingOlder(false);
    }
  };

  const sendMutation = useMutation({
    mutationFn: (text: string) => sendMessage(conversationId, text),
    onSuccess: (created) => {
      setDraft('');
      setSendError(null);
      setNowMs(Date.now());
      scrollAdjustRef.current.mode = 'bottom';

      queryClient.setQueryData<ConversationDetail>(
        ['conversation-messages', conversationId],
        (prev) => {
          if (!prev) return prev;
          const exists = prev.messages.some((m) => m.id === created.id);
          return {
            ...prev,
            messages: exists ? prev.messages : [...prev.messages, created],
          };
        },
      );
      void queryClient.invalidateQueries({ queryKey: ['conversations'] });
    },
    onError: (error: Error) => {
      // 409/20005 拉黑拦截、400/10001 敏感词等：保留草稿，展示错误信息
      setSendError(error.message || '发送失败');
    },
  });

  const recallMutation = useMutation({
    mutationFn: (messageId: Id) => recallMessage(messageId),
    onSuccess: (recalled) => {
      queryClient.setQueryData<ConversationDetail>(
        ['conversation-messages', conversationId],
        (prev) => {
          if (!prev) return prev;
          return {
            ...prev,
            messages: prev.messages.map((m) =>
              m.id === recalled.id
                ? {
                    ...recalled,
                    status: 'RECALLED',
                    isRecalled: true,
                    content: '该消息已撤回',
                  }
                : m,
            ),
          };
        },
      );
      void queryClient.invalidateQueries({ queryKey: ['conversations'] });
    },
    onError: (error: Error) => {
      setNowMs(Date.now());
      if (
        error instanceof ApiError &&
        error.code === ErrorCode.STATE_NOT_ALLOWED
      ) {
        toast.error(error.message || '已超过撤回时间限制');
      }
    },
  });

  const deleteMsgMutation = useMutation({
    mutationFn: (messageId: Id) => deleteMessageForMe(messageId),
    onSuccess: (res, messageId) => {
      setPendingDeleteMsg(null);
      setMessageUnread(res.totalUnreadCount);
      queryClient.setQueryData<ConversationDetail>(
        ['conversation-messages', conversationId],
        (prev) => {
          if (!prev) return prev;
          return {
            ...prev,
            messages: prev.messages.filter((m) => m.id !== messageId),
          };
        },
      );
      void queryClient.invalidateQueries({ queryKey: ['conversations'] });
      toast.success('已从你的聊天记录中删除');
    },
  });

  const hideConvMutation = useMutation({
    mutationFn: ({ id, clearHistory }: { id: Id; clearHistory: boolean }) =>
      hideConversation(id, clearHistory),
    onSuccess: (res, { id }) => {
      setPendingHideConv(null);
      setMessageUnread(res.totalUnreadCount);
      queryClient.setQueriesData<PageResult<ConversationItem>>(
        { queryKey: ['conversations'] },
        (old) => {
          if (!old) return old;
          return {
            ...old,
            list: old.list.filter((c) => c.id !== id),
            total: Math.max(0, old.total - 1),
          };
        },
      );
      void queryClient.invalidateQueries({ queryKey: ['conversations'] });
      if (id === conversationId) {
        queryClient.removeQueries({ queryKey: ['conversation-messages', id] });
        navigate('/messages', { replace: true });
      }
      toast.success('会话已隐藏');
    },
  });

  const handleSend = () => {
    const trimmed = draft.trim();
    if (!trimmed || sendMutation.isPending || !conversationId) return;
    if (trimmed.length > MAX_MESSAGE_LENGTH) {
      setSendError(`私信最多 ${MAX_MESSAGE_LENGTH} 个字符`);
      return;
    }
    setSendError(null);
    sendMutation.mutate(trimmed);
  };

  const showListOnMobile = !conversationId;

  return (
    <div className="mx-auto max-w-6xl">
      <div className="overflow-hidden rounded-xl border border-slate-200 bg-white md:grid md:h-[calc(100vh-11rem)] md:min-h-[540px] md:grid-cols-[320px_1fr] dark:border-slate-800 dark:bg-slate-900">
        {/* 左栏：会话列表 */}
        <aside
          className={cn(
            'flex flex-col border-slate-200 md:border-r dark:border-slate-800',
            showListOnMobile ? 'flex' : 'hidden md:flex',
          )}
        >
          <div className="flex items-center justify-between border-b border-slate-200 px-4 py-3 dark:border-slate-800">
            <h1 className="text-base font-semibold text-slate-900 dark:text-slate-100">
              私信会话
            </h1>
            {conversationsQuery.data && (
              <span className="text-xs text-slate-400">
                共 {conversationsQuery.data.total} 个
              </span>
            )}
          </div>

          <div className="flex-1 overflow-y-auto">
            {conversationsQuery.isLoading ? (
              <div className="p-3">
                <ListSkeleton rows={4} />
              </div>
            ) : conversationsQuery.isError ? (
              <div className="p-4">
                <ErrorState
                  message={
                    conversationsQuery.error instanceof Error
                      ? conversationsQuery.error.message
                      : '会话加载失败'
                  }
                  onRetry={() => void conversationsQuery.refetch()}
                />
              </div>
            ) : !conversationsQuery.data ||
              conversationsQuery.data.list.length === 0 ? (
              <EmptyState
                icon={
                  <Mail className="h-9 w-9 text-slate-300 dark:text-slate-600" />
                }
                title="暂无私信会话"
                description="访问任意用户的个人主页即可向 Ta 发起私信"
                className="py-12"
              />
            ) : (
              <div className="divide-y divide-slate-100 dark:divide-slate-800">
                {conversationsQuery.data.list.map((conv) => {
                  const active = conv.id === conversationId;
                  return (
                    <div
                      key={conv.id}
                      className={cn(
                        'group relative flex items-start gap-3 p-3.5 transition hover:bg-slate-50 dark:hover:bg-slate-800/60',
                        active && 'bg-brand-50/70 dark:bg-brand-950/35',
                      )}
                    >
                      <Link
                        to={`/messages/${conv.id}`}
                        className="flex min-w-0 flex-1 items-start gap-3"
                      >
                        <div className="relative shrink-0">
                          <Avatar
                            nickname={conv.peer.nickname}
                            avatarUrl={conv.peer.avatarUrl}
                            size="md"
                          />
                          {conv.unreadCount > 0 && (
                            <span className="absolute -top-1 -right-1 flex h-4 min-w-4 items-center justify-center rounded-full bg-rose-600 px-1 text-[10px] font-semibold text-white">
                              {conv.unreadCount > 99 ? '99+' : conv.unreadCount}
                            </span>
                          )}
                        </div>

                        <div className="min-w-0 flex-1">
                          <div className="flex items-center justify-between gap-2">
                            <span className="truncate text-sm font-medium text-slate-900 dark:text-slate-100">
                              {conv.peer.nickname}
                            </span>
                            <time className="shrink-0 text-[11px] text-slate-400">
                              {formatRelative(
                                conv.lastMessageAt ?? conv.createdAt,
                              )}
                            </time>
                          </div>
                          <p className="mt-1 truncate text-xs text-slate-500 dark:text-slate-400">
                            {formatConversationPreview(conv)}
                          </p>
                        </div>
                      </Link>

                      <button
                        type="button"
                        onClick={(e) => {
                          e.preventDefault();
                          e.stopPropagation();
                          setClearHistoryOnHide(true);
                          setPendingHideConv(conv);
                        }}
                        aria-label={`隐藏与 ${conv.peer.nickname} 的会话`}
                        title="隐藏会话"
                        className="mt-0.5 shrink-0 rounded-lg p-1.5 text-slate-400 opacity-100 transition hover:bg-slate-200/70 hover:text-slate-700 sm:opacity-0 sm:group-hover:opacity-100 sm:group-focus-within:opacity-100 dark:hover:bg-slate-700 dark:hover:text-slate-200"
                      >
                        <EyeOff className="h-3.5 w-3.5" />
                      </button>
                    </div>
                  );
                })}
              </div>
            )}
          </div>

          {conversationsQuery.data && conversationsQuery.data.total > 10 && (
            <div className="border-t border-slate-200 p-2.5 dark:border-slate-800">
              <Pagination
                page={conversationsQuery.data.page}
                pageSize={conversationsQuery.data.pageSize}
                total={conversationsQuery.data.total}
                onChange={setConvPage}
              />
            </div>
          )}
        </aside>

        {/* 右栏：聊天窗口 */}
        <section
          className={cn(
            'flex min-h-[520px] flex-col md:min-h-0',
            showListOnMobile ? 'hidden md:flex' : 'flex',
          )}
        >
          {!conversationId ? (
            <div className="flex flex-1 items-center justify-center p-6">
              <EmptyState
                icon={
                  <Mail className="h-10 w-10 text-slate-300 dark:text-slate-600" />
                }
                title="选择一个会话开始聊天"
                description="在左侧选择已有会话，或前往用户主页发起新的私信"
              />
            </div>
          ) : detailQuery.isLoading ? (
            <div className="flex-1 p-6">
              <ListSkeleton rows={5} />
            </div>
          ) : detailQuery.isError || !detailQuery.data ? (
            <div className="flex-1 p-6">
              <ErrorState
                message={
                  detailQuery.error instanceof Error
                    ? detailQuery.error.message
                    : '会话不存在或已不可访问'
                }
                onRetry={() => void detailQuery.refetch()}
              />
            </div>
          ) : (
            <>
              {/* 聊天头部 */}
              <div className="flex items-center justify-between gap-3 border-b border-slate-200 px-4 py-3 dark:border-slate-800">
                <div className="flex items-center gap-2.5">
                  <Link
                    to="/messages"
                    aria-label="返回会话列表"
                    className="rounded-lg p-1.5 text-slate-500 hover:bg-slate-100 md:hidden dark:text-slate-400 dark:hover:bg-slate-800"
                  >
                    <ArrowLeft className="h-4 w-4" />
                  </Link>
                  <Link
                    to={`/users/${detailQuery.data.conversation.peer.id}`}
                    className="flex items-center gap-2.5 hover:text-brand-600"
                  >
                    <Avatar
                      nickname={detailQuery.data.conversation.peer.nickname}
                      avatarUrl={detailQuery.data.conversation.peer.avatarUrl}
                      size="sm"
                    />
                    <span className="text-sm font-semibold text-slate-900 dark:text-slate-100">
                      {detailQuery.data.conversation.peer.nickname}
                    </span>
                  </Link>
                </div>

                <button
                  type="button"
                  onClick={() => {
                    setClearHistoryOnHide(true);
                    setPendingHideConv(detailQuery.data.conversation);
                  }}
                  className="inline-flex items-center gap-1 rounded-lg border border-slate-200 px-2.5 py-1 text-xs text-slate-600 hover:bg-slate-50 dark:border-slate-700 dark:text-slate-300 dark:hover:bg-slate-800"
                >
                  <EyeOff className="h-3.5 w-3.5" />
                  隐藏会话
                </button>
              </div>

              {/* 消息流 */}
              <div
                ref={scrollRef}
                className="flex-1 space-y-3 overflow-y-auto p-4"
              >
                {detailQuery.data.hasMore && (
                  <div className="flex justify-center pb-2">
                    <button
                      type="button"
                      onClick={() => void handleLoadOlder()}
                      disabled={loadingOlder}
                      className="inline-flex items-center gap-1.5 rounded-full border border-slate-200 bg-white px-3.5 py-1 text-xs font-medium text-slate-600 hover:bg-slate-50 disabled:opacity-50 dark:border-slate-700 dark:bg-slate-800 dark:text-slate-300 dark:hover:bg-slate-700"
                    >
                      {loadingOlder && (
                        <Loader2 className="h-3 w-3 animate-spin" />
                      )}
                      {loadingOlder ? '加载中…' : '加载更多历史消息'}
                    </button>
                  </div>
                )}

                {messages.length === 0 ? (
                  <EmptyState
                    title="暂无聊天记录"
                    description="发送第一条消息开始对话吧"
                    className="py-12"
                  />
                ) : (
                  messages.map((msg) => (
                    <MessageBubble
                      key={msg.id}
                      message={msg}
                      isOwn={currentUser?.id === msg.senderId}
                      peer={detailQuery.data.conversation.peer}
                      nowMs={nowMs}
                      recalling={recallMutation.isPending}
                      onRecall={(m) => recallMutation.mutate(m.id)}
                      onDelete={(m) => setPendingDeleteMsg(m)}
                      onReport={(m) => setPendingReportMsg(m)}
                    />
                  ))
                )}
              </div>

              {/* 发送框 */}
              <div className="border-t border-slate-200 p-3 dark:border-slate-800">
                {sendError && (
                  <p
                    role="alert"
                    className="mb-2 rounded-lg bg-rose-50 px-3 py-1.5 text-xs text-rose-600 dark:bg-rose-950/40 dark:text-rose-400"
                  >
                    {sendError}
                  </p>
                )}

                <div className="flex items-end gap-2">
                  <textarea
                    value={draft}
                    onChange={(e) => setDraft(e.target.value)}
                    onKeyDown={(e) => {
                      if (e.key === 'Enter' && !e.shiftKey) {
                        e.preventDefault();
                        handleSend();
                      }
                    }}
                    rows={2}
                    maxLength={MAX_MESSAGE_LENGTH}
                    placeholder="输入私信内容（Enter 发送，Shift+Enter 换行）…"
                    className="flex-1 resize-none rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm text-slate-900 outline-none transition placeholder:text-slate-400 focus:border-brand-500 dark:border-slate-700 dark:bg-slate-800 dark:text-slate-100"
                  />
                  <button
                    type="button"
                    onClick={handleSend}
                    disabled={sendMutation.isPending || draft.trim().length === 0}
                    className="inline-flex h-10 shrink-0 items-center gap-1.5 rounded-lg bg-brand-600 px-4 text-sm font-medium text-white transition hover:bg-brand-700 disabled:cursor-not-allowed disabled:opacity-50"
                  >
                    <Send className="h-4 w-4" />
                    {sendMutation.isPending ? '发送中…' : '发送'}
                  </button>
                </div>
              </div>
            </>
          )}
        </section>
      </div>

      {/* 单向删除消息确认弹窗 */}
      <ConfirmDialog
        open={Boolean(pendingDeleteMsg)}
        title="删除消息"
        description="仅从你的聊天记录中删除，不影响对方查看。确定要删除吗？"
        confirmText="删除"
        danger
        loading={deleteMsgMutation.isPending}
        onConfirm={() => {
          if (pendingDeleteMsg) {
            deleteMsgMutation.mutate(pendingDeleteMsg.id);
          }
        }}
        onCancel={() => setPendingDeleteMsg(null)}
      />

      {/* 隐藏会话确认弹窗（含 clearHistory 复选框） */}
      {pendingHideConv &&
        createPortal(
          <div
            className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/50 p-4 backdrop-blur-xs"
            role="dialog"
            aria-modal="true"
            aria-labelledby="hide-conv-title"
            onClick={() =>
              !hideConvMutation.isPending && setPendingHideConv(null)
            }
          >
            <div
              className="w-full max-w-md rounded-xl border border-slate-200 bg-white p-6 shadow-xl dark:border-slate-700 dark:bg-slate-900"
              onClick={(e) => e.stopPropagation()}
            >
              <div className="flex items-start justify-between gap-4">
                <h2
                  id="hide-conv-title"
                  className="text-base font-semibold text-slate-900 dark:text-slate-100"
                >
                  隐藏会话
                </h2>
                <button
                  type="button"
                  onClick={() => setPendingHideConv(null)}
                  disabled={hideConvMutation.isPending}
                  aria-label="关闭"
                  className="rounded-lg p-1 text-slate-400 hover:bg-slate-100 dark:hover:bg-slate-800"
                >
                  <X className="h-4 w-4" />
                </button>
              </div>

              <p className="mt-3 text-sm text-slate-600 dark:text-slate-300">
                仅从你的会话列表隐藏与{' '}
                <span className="font-medium">
                  {pendingHideConv.peer.nickname}
                </span>{' '}
                的对话（对方列表不受影响；有新消息时会话将重新浮出）。
              </p>

              <label className="mt-4 flex cursor-pointer items-center gap-2 text-sm text-slate-700 dark:text-slate-200">
                <input
                  type="checkbox"
                  checked={clearHistoryOnHide}
                  onChange={(e) => setClearHistoryOnHide(e.target.checked)}
                  className="h-4 w-4 rounded border-slate-300 text-brand-600 focus:ring-brand-500"
                />
                同时清空我的历史记录
              </label>

              <div className="mt-6 flex justify-end gap-3">
                <button
                  type="button"
                  onClick={() => setPendingHideConv(null)}
                  disabled={hideConvMutation.isPending}
                  className="rounded-lg border border-slate-300 px-4 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50 disabled:opacity-50 dark:border-slate-600 dark:text-slate-200 dark:hover:bg-slate-800"
                >
                  取消
                </button>
                <button
                  type="button"
                  disabled={hideConvMutation.isPending}
                  onClick={() =>
                    hideConvMutation.mutate({
                      id: pendingHideConv.id,
                      clearHistory: clearHistoryOnHide,
                    })
                  }
                  className="rounded-lg bg-rose-600 px-4 py-2 text-sm font-medium text-white transition hover:bg-rose-700 disabled:opacity-50"
                >
                  {hideConvMutation.isPending ? '处理中…' : '确认隐藏'}
                </button>
              </div>
            </div>
          </div>,
          document.body,
        )}
      <ReportModal
        open={Boolean(pendingReportMsg)}
        targetType="MESSAGE"
        targetId={pendingReportMsg?.id ?? ''}
        targetLabel={pendingReportMsg?.content.slice(0, 80)}
        onClose={() => setPendingReportMsg(null)}
      />
    </div>
  );
}
