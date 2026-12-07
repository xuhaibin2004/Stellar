import { useEffect, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { createPortal } from 'react-dom';
import { AlertTriangle } from 'lucide-react';
import { acknowledgeAnnouncement, listPendingPopups } from '@/api/announcement';
import { MarkdownViewer } from '@/components/markdown/MarkdownViewer';
import { useAuthStore } from '@/stores/authStore';
import { formatDateTime } from '@/utils/format';
import { toast } from 'sonner';

/**
 * 强制弹窗：已登录用户进入站点时拉取需确认的重要公告。
 * 点击「我已知晓」调用 acknowledge，确认后不再弹出。
 *
 * 多条公告时逐条确认（后端最多返回 5 条）。
 */
export function AnnouncementPopupModal() {
  const accessToken = useAuthStore((state) => state.accessToken);
  const queryClient = useQueryClient();
  const [dismissedIds, setDismissedIds] = useState<Set<string>>(() => new Set());

  useEffect(() => {
    if (!accessToken) {
      setDismissedIds(new Set());
    }
  }, [accessToken]);

  const { data } = useQuery({
    queryKey: ['announcements-pending-popups'],
    queryFn: listPendingPopups,
    enabled: Boolean(accessToken),
    staleTime: 60_000,
    // 401 不应导致弹窗反复重试
    retry: false,
  });

  const acknowledge = useMutation({
    mutationFn: (id: string) => acknowledgeAnnouncement(id),
    onSuccess: (_data, id) => {
      // 先本地隐藏已确认公告，确保多条确认与 SSE 新广播不丢帧
      setDismissedIds((prev) => {
        const next = new Set(prev);
        next.add(id);
        return next;
      });
      void queryClient.invalidateQueries({
        queryKey: ['announcements-pending-popups'],
      });
    },
    onError: (error: Error) => {
      toast.error(error.message || '确认失败，请重试');
    },
  });

  const visibleList = (data ?? []).filter((item) => !dismissedIds.has(item.id));
  const current = visibleList[0];

  // 弹窗打开时锁定背景滚动
  useEffect(() => {
    if (!current) return;
    const previous = document.body.style.overflow;
    document.body.style.overflow = 'hidden';
    return () => {
      document.body.style.overflow = previous;
    };
  }, [current]);

  if (!current) return null;

  return createPortal(
    <div
      className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/60 p-4 backdrop-blur-xs"
      role="dialog"
      aria-modal="true"
      aria-labelledby="announcement-popup-title"
    >
      <div className="flex max-h-[85vh] w-full max-w-2xl flex-col rounded-xl border border-slate-200 bg-white shadow-2xl dark:border-slate-700 dark:bg-slate-900">
        {/* 头部 */}
        <div className="flex items-start gap-3 border-b border-slate-200 p-5 dark:border-slate-800">
          <div className="mt-0.5 shrink-0 rounded-lg bg-amber-100 p-2 text-amber-700 dark:bg-amber-950/60 dark:text-amber-300">
            <AlertTriangle className="h-5 w-5" />
          </div>
          <div className="min-w-0 flex-1">
            <h2
              id="announcement-popup-title"
              className="text-base font-semibold text-slate-900 dark:text-slate-100"
            >
              {current.title}
            </h2>
            <p className="mt-1 text-xs text-slate-400">
              发布于 {formatDateTime(current.publishedAt)}
              {visibleList.length > 1 && ` · 待确认 ${visibleList.length} 条`}
            </p>
          </div>
        </div>

        {/* 正文：Markdown 渲染（已开启 rehype-sanitize 清洗） */}
        <div className="min-h-0 flex-1 overflow-y-auto px-5 py-4">
          <MarkdownViewer content={current.contentMarkdown} />
        </div>

        {/* 底部：强制确认，不可误触关闭（无关闭按钮、无遮罩关闭） */}
        <div className="flex justify-end border-t border-slate-200 p-4 dark:border-slate-800">
          <button
            type="button"
            onClick={() => acknowledge.mutate(current.id)}
            disabled={acknowledge.isPending}
            className="rounded-lg bg-brand-600 px-5 py-2 text-sm font-medium text-white transition hover:bg-brand-700 disabled:opacity-50"
          >
            {acknowledge.isPending ? '提交中…' : '我已知晓'}
          </button>
        </div>
      </div>
    </div>,
    document.body,
  );
}
