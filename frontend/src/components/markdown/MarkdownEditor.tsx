import {
  useCallback,
  useRef,
  useState,
  type ChangeEvent,
  type ClipboardEvent,
  type DragEvent,
} from 'react';
import {
  Bold,
  Code,
  Eye,
  Heading,
  Image as ImageIcon,
  Italic,
  Link as LinkIcon,
  List,
  Loader2,
  Pencil,
  Quote,
  SplitSquareHorizontal,
} from 'lucide-react';
import { uploadImage } from '@/api/upload';
import { MarkdownViewer } from './MarkdownViewer';
import { cn } from '@/utils/cn';
import { toast } from 'sonner';

type EditorMode = 'split' | 'edit' | 'preview';

interface ToolbarAction {
  key: string;
  label: string;
  icon: typeof Bold;
  /** 插入的文本片段；{sel} 代表选中内容 */
  template: string;
  /** 是否把选中内容包在中间（否则追加在末尾） */
  wrap?: boolean;
  /** 光标落点偏移（相对片段末尾） */
  cursorOffset?: number;
}

const TOOLBAR_ACTIONS: ToolbarAction[] = [
  { key: 'h2', label: '标题', icon: Heading, template: '## {sel}', wrap: true },
  { key: 'bold', label: '加粗', icon: Bold, template: '**{sel}**', wrap: true },
  { key: 'italic', label: '斜体', icon: Italic, template: '*{sel}*', wrap: true },
  { key: 'quote', label: '引用', icon: Quote, template: '> {sel}', wrap: true },
  { key: 'list', label: '列表', icon: List, template: '- {sel}', wrap: true },
  { key: 'code', label: '代码块', icon: Code, template: '```\n{sel}\n```', wrap: true },
  { key: 'link', label: '链接', icon: LinkIcon, template: '[{sel}](https://)', wrap: true },
];

/**
 * 自研轻量双栏 Markdown 编辑器。
 *
 * 能力：
 * - 工具栏插入标题 / 加粗 / 斜体 / 引用 / 列表 / 代码块 / 链接
 * - 粘贴或拖拽图片直接调 POST /api/uploads/images，成功后插入 ![image](url)
 * - 桌面端左右分栏；移动端自动切为「编辑 / 预览」Tab 单栏模式
 */
export function MarkdownEditor({
  value,
  onChange,
  placeholder = '支持 Markdown 语法，可直接粘贴或拖拽图片上传…',
  minRows = 14,
  disabled = false,
  className,
}: {
  value: string;
  onChange: (next: string) => void;
  placeholder?: string;
  minRows?: number;
  disabled?: boolean;
  className?: string;
}) {
  const textareaRef = useRef<HTMLTextAreaElement>(null);
  const fileInputRef = useRef<HTMLInputElement>(null);
  const [mode, setMode] = useState<EditorMode>('split');
  const [uploading, setUploading] = useState(false);
  const [dragging, setDragging] = useState(false);

  /** 在光标处插入文本。 */
  const insertAtCursor = useCallback(
    (snippet: string) => {
      const el = textareaRef.current;
      if (!el) {
        onChange(value + snippet);
        return;
      }
      const start = el.selectionStart ?? value.length;
      const end = el.selectionEnd ?? value.length;
      const next = value.slice(0, start) + snippet + value.slice(end);
      onChange(next);

      // 恢复光标到插入内容末尾
      requestAnimationFrame(() => {
        const pos = start + snippet.length;
        el.focus();
        el.setSelectionRange(pos, pos);
      });
    },
    [onChange, value],
  );

  /** 工具栏动作：包裹选中内容或追加片段。 */
  const applyAction = (action: ToolbarAction) => {
    const el = textareaRef.current;
    if (!el) return;
    const start = el.selectionStart ?? 0;
    const end = el.selectionEnd ?? 0;
    const selected = value.slice(start, end);

    let snippet: string;
    if (action.wrap) {
      const [prefix, suffix = ''] = action.template.split('{sel}');
      snippet = `${prefix}${selected}${suffix}`;
    } else {
      snippet = action.template;
    }

    const next = value.slice(0, start) + snippet + value.slice(end);
    onChange(next);

    requestAnimationFrame(() => {
      el.focus();
      if (selected) {
        // 选中内容仍在中间，重新选中它
        const prefixLen = action.wrap
          ? action.template.split('{sel}')[0].length
          : 0;
        el.setSelectionRange(start + prefixLen, start + prefixLen + selected.length);
      } else {
        const pos = start + snippet.length;
        el.setSelectionRange(pos, pos);
      }
    });
  };

  /** 上传单张图片并插入 Markdown。 */
  const handleUpload = useCallback(
    async (file: File) => {
      setUploading(true);
      try {
        const result = await uploadImage(file);
        insertAtCursor(`\n![${file.name}](${result.url})\n`);
        toast.success('图片已上传');
      } catch (error) {
        toast.error(error instanceof Error ? error.message : '图片上传失败');
      } finally {
        setUploading(false);
      }
    },
    [insertAtCursor],
  );

  /** 粘贴：剪贴板含图片文件时上传。 */
  const handlePaste = (event: ClipboardEvent<HTMLTextAreaElement>) => {
    const items = event.clipboardData?.items;
    if (!items) return;
    for (const item of Array.from(items)) {
      if (item.type.startsWith('image/')) {
        const file = item.getAsFile();
        if (file) {
          event.preventDefault();
          void handleUpload(file);
          return;
        }
      }
    }
  };

  /** 拖拽上传。 */
  const handleDrop = (event: DragEvent<HTMLTextAreaElement>) => {
    event.preventDefault();
    setDragging(false);
    const files = Array.from(event.dataTransfer?.files ?? []);
    const image = files.find((f) => f.type.startsWith('image/'));
    if (image) void handleUpload(image);
  };

  const handleFileChange = (event: ChangeEvent<HTMLInputElement>) => {
    const file = event.target.files?.[0];
    if (file) void handleUpload(file);
    // 允许重复选择同一文件
    event.target.value = '';
  };

  return (
    <div
      className={cn(
        'overflow-hidden rounded-xl border border-slate-200 bg-white dark:border-slate-700 dark:bg-slate-900',
        dragging && 'ring-2 ring-brand-500',
        className,
      )}
    >
      {/* 工具栏 */}
      <div className="flex flex-wrap items-center gap-1 border-b border-slate-200 bg-slate-50 px-2 py-1.5 dark:border-slate-700 dark:bg-slate-800/60">
        {TOOLBAR_ACTIONS.map((action) => {
          const Icon = action.icon;
          return (
            <button
              key={action.key}
              type="button"
              onClick={() => applyAction(action)}
              disabled={disabled || uploading}
              title={action.label}
              aria-label={action.label}
              className="rounded-md p-1.5 text-slate-600 transition hover:bg-slate-200/70 hover:text-slate-900 disabled:opacity-40 dark:text-slate-300 dark:hover:bg-slate-700"
            >
              <Icon className="h-4 w-4" />
            </button>
          );
        })}

        <button
          type="button"
          onClick={() => fileInputRef.current?.click()}
          disabled={disabled || uploading}
          title="上传图片"
          aria-label="上传图片"
          className="rounded-md p-1.5 text-slate-600 transition hover:bg-slate-200/70 hover:text-slate-900 disabled:opacity-40 dark:text-slate-300 dark:hover:bg-slate-700"
        >
          {uploading ? (
            <Loader2 className="h-4 w-4 animate-spin" />
          ) : (
            <ImageIcon className="h-4 w-4" />
          )}
        </button>
        <input
          ref={fileInputRef}
          type="file"
          accept="image/png,image/jpeg,image/gif,image/webp"
          onChange={handleFileChange}
          className="hidden"
        />

        {/* 视图切换：桌面默认分栏；移动端用 Tab */}
        <div className="ml-auto flex items-center gap-0.5 rounded-lg bg-slate-200/70 p-0.5 dark:bg-slate-700">
          <button
            type="button"
            onClick={() => setMode('edit')}
            className={cn(
              'inline-flex items-center gap-1 rounded-md px-2 py-1 text-xs font-medium transition',
              mode === 'edit'
                ? 'bg-white text-slate-900 shadow-xs dark:bg-slate-900 dark:text-slate-100'
                : 'text-slate-600 dark:text-slate-300',
            )}
          >
            <Pencil className="h-3 w-3" />
            编辑
          </button>
          <button
            type="button"
            onClick={() => setMode('preview')}
            className={cn(
              'inline-flex items-center gap-1 rounded-md px-2 py-1 text-xs font-medium transition',
              mode === 'preview'
                ? 'bg-white text-slate-900 shadow-xs dark:bg-slate-900 dark:text-slate-100'
                : 'text-slate-600 dark:text-slate-300',
            )}
          >
            <Eye className="h-3 w-3" />
            预览
          </button>
          <button
            type="button"
            onClick={() => setMode('split')}
            className={cn(
              'hidden items-center gap-1 rounded-md px-2 py-1 text-xs font-medium transition md:inline-flex',
              mode === 'split'
                ? 'bg-white text-slate-900 shadow-xs dark:bg-slate-900 dark:text-slate-100'
                : 'text-slate-600 dark:text-slate-300',
            )}
          >
            <SplitSquareHorizontal className="h-3 w-3" />
            分栏
          </button>
        </div>
      </div>

      {/* 编辑区 / 预览区 */}
      <div
        className={cn(
          'grid',
          mode === 'split' ? 'md:grid-cols-2 md:divide-x md:divide-slate-200 dark:md:divide-slate-700' : 'grid-cols-1',
        )}
      >
        {mode !== 'preview' && (
          <textarea
            ref={textareaRef}
            value={value}
            onChange={(event) => onChange(event.target.value)}
            onPaste={handlePaste}
            onDragOver={(event) => {
              event.preventDefault();
              setDragging(true);
            }}
            onDragLeave={() => setDragging(false)}
            onDrop={handleDrop}
            placeholder={placeholder}
            disabled={disabled}
            rows={minRows}
            className="w-full resize-y bg-transparent p-3 font-mono text-sm leading-relaxed text-slate-900 outline-none placeholder:text-slate-400 disabled:opacity-60 dark:text-slate-100"
          />
        )}

        {mode !== 'edit' && (
          <div
            className={cn(
              'min-h-[200px] overflow-auto p-3',
              mode === 'split' && 'hidden md:block',
            )}
          >
            {value.trim() ? (
              <MarkdownViewer content={value} />
            ) : (
              <p className="text-sm text-slate-400">预览将显示在这里…</p>
            )}
          </div>
        )}
      </div>
    </div>
  );
}
