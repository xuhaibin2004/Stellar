import { useState } from 'react';
import { AlertCircle, Check, Copy, Download } from 'lucide-react';
import { toast } from 'sonner';

export interface RecoveryCodesModalProps {
  codes: string[];
  title?: string;
  description?: string;
  confirmLabel?: string;
  onDone: () => void;
}

/**
 * 一次性恢复码保存弹窗：不可误触关闭。
 * 复用于登录强制 2FA 注册与账号安全中心开启/重生成恢复码。
 */
export function RecoveryCodesModal({
  codes,
  title = '请立即保存恢复码',
  description,
  confirmLabel = '完成并进入首页',
  onDone,
}: RecoveryCodesModalProps) {
  const [acknowledged, setAcknowledged] = useState(false);
  const [copied, setCopied] = useState(false);

  const copyAll = async () => {
    try {
      await navigator.clipboard.writeText(codes.join('\n'));
      setCopied(true);
      toast.success('恢复码已复制');
      window.setTimeout(() => setCopied(false), 2000);
    } catch {
      toast.error('复制失败，请手动选择复制');
    }
  };

  const download = () => {
    const blob = new Blob(
      [
        `New Stellar（繁星阁）两步验证恢复码\n生成时间：${new Date().toLocaleString('zh-CN')}\n\n${codes.join('\n')}\n\n请妥善保管，每个恢复码仅可使用一次。\n`,
      ],
      { type: 'text/plain;charset=utf-8' },
    );
    const url = URL.createObjectURL(blob);
    const link = document.createElement('a');
    link.href = url;
    link.download = 'new-stellar-recovery-codes.txt';
    link.click();
    URL.revokeObjectURL(url);
  };

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/70 p-4 backdrop-blur-xs"
      role="dialog"
      aria-modal="true"
      aria-labelledby="recovery-title"
    >
      <div className="flex max-h-[90vh] w-full max-w-lg flex-col rounded-xl border border-slate-200 bg-white shadow-2xl dark:border-slate-700 dark:bg-slate-900">
        <div className="border-b border-slate-200 p-5 dark:border-slate-800">
          <div className="flex items-center gap-2 text-amber-600 dark:text-amber-400">
            <AlertCircle className="h-5 w-5" />
            <h2
              id="recovery-title"
              className="text-base font-semibold text-slate-900 dark:text-slate-100"
            >
              {title}
            </h2>
          </div>
          <p className="mt-2 text-sm text-slate-600 dark:text-slate-300">
            {description ?? (
              <>
                这 {codes.length} 个恢复码<strong>仅此一次显示</strong>，关闭后无法再次查看。
                当验证器不可用时可用它登录，每个恢复码只能使用一次。
              </>
            )}
          </p>
        </div>

        <div className="min-h-0 flex-1 overflow-y-auto p-5">
          <div className="grid grid-cols-2 gap-2 rounded-lg bg-slate-50 p-3 font-mono text-sm dark:bg-slate-800">
            {codes.map((code) => (
              <div
                key={code}
                className="rounded bg-white px-2 py-1.5 text-center text-slate-800 select-all dark:bg-slate-900 dark:text-slate-200"
              >
                {code}
              </div>
            ))}
          </div>

          <div className="mt-4 flex gap-2">
            <button
              type="button"
              onClick={() => void copyAll()}
              className="inline-flex flex-1 items-center justify-center gap-1.5 rounded-lg border border-slate-300 px-3 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50 dark:border-slate-600 dark:text-slate-200 dark:hover:bg-slate-800"
            >
              {copied ? <Check className="h-4 w-4" /> : <Copy className="h-4 w-4" />}
              {copied ? '已复制' : '一键复制'}
            </button>
            <button
              type="button"
              onClick={download}
              className="inline-flex flex-1 items-center justify-center gap-1.5 rounded-lg border border-slate-300 px-3 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50 dark:border-slate-600 dark:text-slate-200 dark:hover:bg-slate-800"
            >
              <Download className="h-4 w-4" />
              下载 .txt
            </button>
          </div>
        </div>

        <div className="border-t border-slate-200 p-5 dark:border-slate-800">
          <label className="flex cursor-pointer items-start gap-2 text-sm text-slate-700 dark:text-slate-200">
            <input
              type="checkbox"
              checked={acknowledged}
              onChange={(event) => setAcknowledged(event.target.checked)}
              className="mt-0.5 rounded border-slate-300"
            />
            <span>我已安全保存恢复码（关闭后无法再次查看）</span>
          </label>
          <button
            type="button"
            onClick={onDone}
            disabled={!acknowledged}
            className="mt-4 w-full rounded-lg bg-brand-600 px-4 py-2 text-sm font-medium text-white transition hover:bg-brand-700 disabled:cursor-not-allowed disabled:opacity-40"
          >
            {confirmLabel}
          </button>
        </div>
      </div>
    </div>
  );
}
