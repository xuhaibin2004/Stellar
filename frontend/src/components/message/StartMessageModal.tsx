import { useEffect, useState } from 'react';
import { createPortal } from 'react-dom';
import { useNavigate } from 'react-router-dom';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { Send, X } from 'lucide-react';
import { startConversation } from '@/api/message';
import { Avatar } from '@/components/content/PostCard';
import type { Id } from '@/types/api';
import { toast } from 'sonner';

const MAX_LENGTH = 1000;

/** 发起 1v1 私信弹窗（从公开用户主页触发）。 */
export function StartMessageModal({
  open,
  recipient,
  onClose,
}: {
  open: boolean;
  recipient: {
    id: Id;
    nickname: string;
    avatarUrl: string | null;
  };
  onClose: () => void;
}) {
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const [content, setContent] = useState('');
  const [errorMessage, setErrorMessage] = useState<string | null>(null);

  useEffect(() => {
    if (!open) {
      setErrorMessage(null);
    }
  }, [open]);

  const sendMutation = useMutation({
    mutationFn: (text: string) => startConversation(recipient.id, text),
    onSuccess: (res) => {
      setContent('');
      setErrorMessage(null);
      toast.success('私信已发送');
      void queryClient.invalidateQueries({ queryKey: ['conversations'] });
      onClose();
      navigate(`/messages/${res.conversationId}`);
    },
    onError: (error: Error) => {
      // 保留输入框草稿，并展示明确错误提示
      setErrorMessage(error.message || '发送失败');
    },
  });

  useEffect(() => {
    if (!open) return;
    const handleKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape' && !sendMutation.isPending) {
        onClose();
      }
    };
    window.addEventListener('keydown', handleKey);
    return () => window.removeEventListener('keydown', handleKey);
  }, [open, sendMutation.isPending, onClose]);

  if (!open) return null;

  const trimmed = content.trim();

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    if (!trimmed || sendMutation.isPending) return;
    if (trimmed.length > MAX_LENGTH) {
      setErrorMessage(`私信最多 ${MAX_LENGTH} 个字符`);
      return;
    }
    setErrorMessage(null);
    sendMutation.mutate(trimmed);
  };

  return createPortal(
    <div
      className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/50 p-4 backdrop-blur-xs"
      role="dialog"
      aria-modal="true"
      aria-labelledby="start-message-title"
      onClick={() => !sendMutation.isPending && onClose()}
    >
      <div
        className="w-full max-w-lg rounded-xl border border-slate-200 bg-white p-6 shadow-xl dark:border-slate-700 dark:bg-slate-900"
        onClick={(e) => e.stopPropagation()}
      >
        <div className="flex items-center justify-between gap-4">
          <div className="flex items-center gap-2.5">
            <Avatar
              nickname={recipient.nickname}
              avatarUrl={recipient.avatarUrl}
              size="sm"
            />
            <h2
              id="start-message-title"
              className="text-base font-semibold text-slate-900 dark:text-slate-100"
            >
              给 {recipient.nickname} 发私信
            </h2>
          </div>
          <button
            type="button"
            onClick={onClose}
            disabled={sendMutation.isPending}
            aria-label="关闭"
            className="rounded-lg p-1 text-slate-400 hover:bg-slate-100 hover:text-slate-600 dark:hover:bg-slate-800"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        <form onSubmit={handleSubmit} className="mt-4 space-y-3">
          <textarea
            value={content}
            onChange={(e) => setContent(e.target.value)}
            rows={4}
            maxLength={MAX_LENGTH}
            autoFocus
            placeholder="输入私信内容（1–1000 字符）…"
            className="w-full resize-y rounded-lg border border-slate-300 bg-white p-3 text-sm text-slate-900 outline-none transition placeholder:text-slate-400 focus:border-brand-500 dark:border-slate-700 dark:bg-slate-800 dark:text-slate-100"
          />

          {errorMessage && (
            <p
              role="alert"
              className="rounded-lg bg-rose-50 px-3 py-2 text-xs text-rose-600 dark:bg-rose-950/40 dark:text-rose-400"
            >
              {errorMessage}
            </p>
          )}

          <div className="flex items-center justify-between pt-1">
            <span className="text-xs text-slate-400">
              {trimmed.length} / {MAX_LENGTH}
            </span>

            <div className="flex gap-2">
              <button
                type="button"
                onClick={onClose}
                disabled={sendMutation.isPending}
                className="rounded-lg border border-slate-300 px-4 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50 disabled:opacity-50 dark:border-slate-600 dark:text-slate-200 dark:hover:bg-slate-800"
              >
                取消
              </button>
              <button
                type="submit"
                disabled={sendMutation.isPending || trimmed.length === 0}
                className="inline-flex items-center gap-1.5 rounded-lg bg-brand-600 px-4 py-2 text-sm font-medium text-white transition hover:bg-brand-700 disabled:cursor-not-allowed disabled:opacity-50"
              >
                <Send className="h-4 w-4" />
                {sendMutation.isPending ? '发送中…' : '发送'}
              </button>
            </div>
          </div>
        </form>
      </div>
    </div>,
    document.body,
  );
}
