import { useEffect, useRef, useState } from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { Loader2, Search } from 'lucide-react';
import { searchSuggest } from '@/api/search';
import type { SearchSuggestion } from '@/types/search';
import { HighlightText } from '@/components/common/HighlightText';
import { cn } from '@/utils/cn';

/** 联想项类型标签。 */
const TYPE_LABEL: Record<string, string> = {
  post: '帖子',
  question: '问题',
  answer: '回答',
  user: '用户',
  tag: '标签',
};

/** 联想项点击跳转路径。 */
function suggestionPath(item: SearchSuggestion): string {
  switch (item.type) {
    case 'post':
      return `/posts/${item.id}`;
    case 'question':
      return `/questions/${item.id}`;
    case 'answer':
      // 回答没有独立详情页，跳到所属问题；后端未返回 questionId 时退回搜索页
      return `/search?q=${encodeURIComponent(item.text)}&type=answer`;
    case 'user':
      return `/users/${item.id}`;
    case 'tag':
      return `/tags/${item.id}`;
    default:
      return `/search?q=${encodeURIComponent(item.text)}`;
  }
}

/** 防抖 hook。 */
function useDebouncedValue<T>(value: T, delay: number): T {
  const [debounced, setDebounced] = useState(value);
  useEffect(() => {
    const timer = window.setTimeout(() => setDebounced(value), delay);
    return () => window.clearTimeout(timer);
  }, [value, delay]);
  return debounced;
}

/** 顶栏全局搜索框：防抖 300ms 联想 + 回车跳搜索页。 */
export function SearchBarWithSuggest() {
  const navigate = useNavigate();
  const [searchParams] = useSearchParams();
  const [input, setInput] = useState(searchParams.get('q') ?? '');
  const [open, setOpen] = useState(false);
  const [activeIndex, setActiveIndex] = useState(-1);
  const containerRef = useRef<HTMLDivElement>(null);

  const debounced = useDebouncedValue(input.trim(), 300);

  const { data: suggestions, isFetching } = useQuery({
    queryKey: ['search-suggest', debounced],
    queryFn: () => searchSuggest(debounced, 8),
    enabled: debounced.length > 0 && open,
    staleTime: 30_000,
  });

  // 点击外部关闭下拉
  useEffect(() => {
    const handler = (event: MouseEvent) => {
      if (
        containerRef.current &&
        !containerRef.current.contains(event.target as Node)
      ) {
        setOpen(false);
      }
    };
    document.addEventListener('mousedown', handler);
    return () => document.removeEventListener('mousedown', handler);
  }, []);

  const list = suggestions ?? [];

  const goSearch = (keyword: string) => {
    const q = keyword.trim();
    if (!q) return;
    setOpen(false);
    navigate(`/search?q=${encodeURIComponent(q)}`);
  };

  const handleKeyDown = (event: React.KeyboardEvent<HTMLInputElement>) => {
    if (event.key === 'Enter') {
      event.preventDefault();
      // 选中某条联想项时回车直达详情
      if (open && activeIndex >= 0 && list[activeIndex]) {
        const item = list[activeIndex];
        setOpen(false);
        navigate(suggestionPath(item));
        return;
      }
      goSearch(input);
      return;
    }
    if (event.key === 'ArrowDown') {
      event.preventDefault();
      setActiveIndex((prev) => (list.length ? (prev + 1) % list.length : -1));
      return;
    }
    if (event.key === 'ArrowUp') {
      event.preventDefault();
      setActiveIndex((prev) =>
        list.length ? (prev - 1 + list.length) % list.length : -1,
      );
      return;
    }
    if (event.key === 'Escape') {
      setOpen(false);
    }
  };

  return (
    <div ref={containerRef} className="relative">
      <div className="relative">
        <Search className="pointer-events-none absolute top-1/2 left-3 h-4 w-4 -translate-y-1/2 text-slate-400" />
        <input
          type="search"
          value={input}
          onChange={(event) => {
            setInput(event.target.value);
            setOpen(true);
            setActiveIndex(-1);
          }}
          onFocus={() => setOpen(true)}
          onKeyDown={handleKeyDown}
          placeholder="搜索帖子、问题、用户、标签…"
          aria-label="全站搜索"
          aria-expanded={open && list.length > 0}
          aria-autocomplete="list"
          className="w-full rounded-lg border border-slate-200 bg-slate-50 py-1.5 pr-8 pl-9 text-sm text-slate-900 transition outline-none placeholder:text-slate-400 focus:border-brand-500 focus:bg-white dark:border-slate-700 dark:bg-slate-800 dark:text-slate-100 dark:focus:bg-slate-900"
        />
        {isFetching && (
          <Loader2 className="absolute top-1/2 right-2.5 h-4 w-4 -translate-y-1/2 animate-spin text-slate-400" />
        )}
      </div>

      {open && debounced.length > 0 && list.length > 0 && (
        <ul
          role="listbox"
          className="absolute top-full right-0 left-0 z-50 mt-1.5 max-h-80 overflow-auto rounded-xl border border-slate-200 bg-white py-1 shadow-lg dark:border-slate-700 dark:bg-slate-900"
        >
          {list.map((item, index) => (
            <li key={`${item.type}-${item.id}`} role="option" aria-selected={index === activeIndex}>
              <button
                type="button"
                onClick={() => {
                  setOpen(false);
                  navigate(suggestionPath(item));
                }}
                onMouseEnter={() => setActiveIndex(index)}
                className={cn(
                  'flex w-full items-center gap-2 px-3 py-2 text-left text-sm',
                  index === activeIndex
                    ? 'bg-slate-100 dark:bg-slate-800'
                    : 'hover:bg-slate-50 dark:hover:bg-slate-800/60',
                )}
              >
                <span className="shrink-0 rounded bg-slate-100 px-1.5 py-0.5 text-[11px] font-medium text-slate-500 dark:bg-slate-800 dark:text-slate-400">
                  {TYPE_LABEL[item.type] ?? item.type}
                </span>
                <span className="min-w-0 flex-1">
                  <HighlightText
                    text={item.text}
                    highlights={item.highlights}
                    className="block truncate text-slate-800 dark:text-slate-100"
                  />
                  {item.subtitle && (
                    <span className="block truncate text-xs text-slate-400">
                      {item.subtitle}
                    </span>
                  )}
                </span>
              </button>
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}
