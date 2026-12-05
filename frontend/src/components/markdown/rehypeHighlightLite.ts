import { createLowlight } from 'lowlight';
import { visit } from 'unist-util-visit';
import { toText } from 'hast-util-to-text';
import java from 'highlight.js/lib/languages/java';
import javascript from 'highlight.js/lib/languages/javascript';
import typescript from 'highlight.js/lib/languages/typescript';
import python from 'highlight.js/lib/languages/python';
import go from 'highlight.js/lib/languages/go';
import rust from 'highlight.js/lib/languages/rust';
import sql from 'highlight.js/lib/languages/sql';
import bash from 'highlight.js/lib/languages/bash';
import json from 'highlight.js/lib/languages/json';
import xml from 'highlight.js/lib/languages/xml';
import css from 'highlight.js/lib/languages/css';
import yaml from 'highlight.js/lib/languages/yaml';
import markdown from 'highlight.js/lib/languages/markdown';

/**
 * 轻量代码高亮插件。
 *
 * 为什么不用 rehype-highlight：它依赖 lowlight 全量语言包（common 子集仍有 30+ 语言），
 * 会把 markdown 相关 chunk 撑到 350kB+。这里显式注册技术社区最常用的十几种语言，
 * 体积降到约三分之一；未注册的语言保持原样输出，不影响可读性。
 */
const lowlight = createLowlight();

lowlight.register('java', java);
lowlight.register('javascript', javascript);
lowlight.register('js', javascript);
lowlight.register('typescript', typescript);
lowlight.register('ts', typescript);
lowlight.register('python', python);
lowlight.register('py', python);
lowlight.register('go', go);
lowlight.register('rust', rust);
lowlight.register('rs', rust);
lowlight.register('sql', sql);
lowlight.register('bash', bash);
lowlight.register('sh', bash);
lowlight.register('shell', bash);
lowlight.register('json', json);
lowlight.register('xml', xml);
lowlight.register('html', xml);
lowlight.register('css', css);
lowlight.register('yaml', yaml);
lowlight.register('yml', yaml);
lowlight.register('markdown', markdown);
lowlight.register('md', markdown);

/** 从 className 中取出 language-xxx。 */
function languageOf(className: unknown): string | null {
  if (!Array.isArray(className)) return null;
  for (const item of className) {
    if (typeof item === 'string' && item.startsWith('language-')) {
      return item.slice('language-'.length);
    }
  }
  return null;
}

/**
 * rehype 插件：对 <pre><code class="language-xxx"> 做语法高亮。
 * 未注册的语言保持原样（不抛错）。
 */
export function rehypeHighlightLite() {
  return (tree: unknown): void => {
    visit(tree as never, 'element', (node: never) => {
      const element = node as unknown as {
        tagName: string;
        properties?: Record<string, unknown>;
        children?: unknown[];
      };

      if (element.tagName !== 'code') return;

      const language = languageOf(element.properties?.className);
      if (!language) return;

      const text = toText(element as never);
      if (!text) return;

      try {
        // 只高亮已注册语言；未注册的保持纯文本，避免 highlightAuto 全量探测拖慢渲染
        if (!lowlight.registered(language)) return;

        const result = lowlight.highlight(language, text);

        element.children = result.children as unknown[];
        const existing = Array.isArray(element.properties?.className)
          ? (element.properties.className as string[])
          : [];
        element.properties = {
          ...element.properties,
          className: [...existing, 'hljs'],
        };
      } catch {
        // 高亮失败：保持原样，避免整篇渲染失败
      }
    });
  };
}
