import { memo } from 'react';
import ReactMarkdown from 'react-markdown';
import remarkGfm from 'remark-gfm';
import rehypeSanitize, { defaultSchema } from 'rehype-sanitize';
import { resolveAssetUrl } from '@/utils/asset';
import { cn } from '@/utils/cn';
import { rehypeHighlightLite } from './rehypeHighlightLite';
import 'highlight.js/styles/github-dark.css';

/**
 * Markdown 渲染的安全策略。
 *
 * 必须开启 rehype-sanitize 防 XSS：后端返回的是用户可控的 Markdown 原文，
 * 未经清洗直接渲染 HTML 会导致存储型 XSS。
 *
 * 插件顺序关键：先高亮、后清洗 —— 让 sanitize 覆盖高亮产生的全部节点，
 * 避免高亮阶段引入的标签绕过清洗。
 */
const sanitizeSchema = {
  ...defaultSchema,
  attributes: {
    ...defaultSchema.attributes,
    code: [
      ...(defaultSchema.attributes?.code ?? []),
      ['className', /^language-./, 'hljs'],
    ],
    span: [...(defaultSchema.attributes?.span ?? []), ['className', /^hljs/]],
    img: [
      ...(defaultSchema.attributes?.img ?? []),
      'src',
      'alt',
      'title',
      'loading',
    ],
    a: [...(defaultSchema.attributes?.a ?? []), 'target', 'rel'],
  },
};

/** Markdown 渲染器：GFM + 按需代码高亮 + XSS 清洗。 */
export const MarkdownViewer = memo(function MarkdownViewer({
  content,
  className,
}: {
  content: string;
  className?: string;
}) {
  return (
    <div className={cn('markdown-body', className)}>
      <ReactMarkdown
        remarkPlugins={[remarkGfm]}
        rehypePlugins={[
          rehypeHighlightLite,
          // sanitize 必须放最后：清洗覆盖高亮阶段产生的所有节点
          [rehypeSanitize, sanitizeSchema],
        ]}
        components={{
          a: ({ href, children, ...props }) => (
            <a
              href={href}
              target="_blank"
              rel="noopener noreferrer nofollow"
              {...props}
            >
              {children}
            </a>
          ),
          img: ({ src, alt, ...props }) => (
            <img
              src={resolveAssetUrl(src) ?? src}
              alt={alt ?? ''}
              loading="lazy"
              {...props}
            />
          ),
        }}
      >
        {content}
      </ReactMarkdown>
    </div>
  );
});
