import { Fragment, type ReactNode } from 'react';
import type { SearchHighlight } from '@/types/search';

/**
 * 高亮文本渲染。
 *
 * 后端返回结构化 highlights（UTF-16 偏移区间，end 为开区间），
 * 这里用纯 React 节点切片渲染 <mark>，禁止 dangerouslySetInnerHTML，杜绝 XSS。
 */
export function HighlightText({
  text,
  highlights,
  className,
}: {
  text: string;
  highlights?: SearchHighlight[] | null;
  className?: string;
}) {
  if (!text) return null;
  if (!highlights || highlights.length === 0) {
    return <span className={className}>{text}</span>;
  }

  // 防御性校验：越界 / 非法 / 重叠区间一律丢弃，避免切出脏片段
  const valid = highlights
    .filter(
      (range) =>
        Number.isInteger(range.start) &&
        Number.isInteger(range.end) &&
        range.start >= 0 &&
        range.end <= text.length &&
        range.start < range.end,
    )
    .sort((a, b) => a.start - b.start);

  if (valid.length === 0) {
    return <span className={className}>{text}</span>;
  }

  const nodes: ReactNode[] = [];
  let cursor = 0;

  valid.forEach((range, index) => {
    // 跳过与前一段重叠的部分
    const start = Math.max(range.start, cursor);
    if (start >= range.end) return;

    if (start > cursor) {
      nodes.push(
        <Fragment key={`t-${index}`}>{text.slice(cursor, start)}</Fragment>,
      );
    }
    nodes.push(
      <mark
        key={`m-${index}`}
        className="rounded bg-amber-200/70 px-0.5 text-slate-900 dark:bg-amber-500/30 dark:text-amber-100"
      >
        {text.slice(start, range.end)}
      </mark>,
    );
    cursor = range.end;
  });

  if (cursor < text.length) {
    nodes.push(<Fragment key="tail">{text.slice(cursor)}</Fragment>);
  }

  return <span className={className}>{nodes}</span>;
}
