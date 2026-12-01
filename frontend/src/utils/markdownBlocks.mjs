import { Marked } from 'marked';
import { markedHighlight } from 'marked-highlight';
import hljs from './highlight.js';

const HTML_ESCAPES = { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' };

function escapeHtml(text) {
  return text.replace(/[&<>"']/g, (char) => HTML_ESCAPES[char]);
}

function unescapeHtml(text) {
  return text
    .replace(/&lt;/g, '<')
    .replace(/&gt;/g, '>')
    .replace(/&quot;/g, '"')
    .replace(/&#39;/g, "'")
    .replace(/&amp;/g, '&');
}

// 原文在进入 marked 前已整体转义（禁止原始 HTML），代码内容需要先还原，
// 再交给只转义一次的 hljs / 行内代码输出，否则会显示成 &lt; 之类的实体
const markdown = new Marked(
  markedHighlight({
    emptyLangClass: 'hljs',
    langPrefix: 'hljs language-',
    highlight(code, lang) {
      const language = hljs.getLanguage(lang) ? lang : 'plaintext';
      return hljs.highlight(unescapeHtml(code), { language }).value;
    }
  }),
  {
    gfm: true,
    breaks: true,
    // 高亮结果与原文相同（如 plaintext）时 marked-highlight 不会标记 escaped，
    // 但代码原文本来就已转义，统一标记以免二次转义
    walkTokens(token) {
      if (token.type === 'code') token.escaped = true;
    },
    renderer: {
      codespan({ text }) {
        return `<code>${text}</code>`;
      }
    }
  }
);

function wrapCodeBlocks(html) {
  return html
    .replace(
      /<pre><code class="hljs(?: language-([^"]*))?">/g,
      (_, lang) => `<div class="code-container">
       <div class="code-header">
         <span class="code-language">${lang || 'text'}</span>
         <button class="copy-btn" type="button" data-copy-code="true">复制</button>
       </div>
       <pre><code class="hljs${lang ? ` language-${lang}` : ''}">`
    )
    .replace(/<\/code><\/pre>/g, '</code></pre></div>');
}

const SKIP_CITATION_TAGS = new Set(['pre', 'code', 'a', 'button']);

/**
 * 将正文中落在有效来源范围内的 [1]、[2] 转为可点击角标按钮，跳过代码与链接标签内部。
 */
function linkifyCitations(html, maxCitations) {
  if (!html || maxCitations <= 0) return html;
  const parts = html.split(/(<[^>]+>)/g);
  let skipDepth = 0;
  for (let i = 0; i < parts.length; i++) {
    const part = parts[i];
    if (!part) continue;
    if (part.startsWith('<')) {
      const match = /^<(\/)?([a-zA-Z0-9-]+)/.exec(part);
      if (match) {
        const tag = match[2].toLowerCase();
        if (SKIP_CITATION_TAGS.has(tag)) {
          if (match[1]) {
            skipDepth = Math.max(0, skipDepth - 1);
          } else if (!part.endsWith('/>')) {
            skipDepth += 1;
          }
        }
      }
      continue;
    }
    if (skipDepth === 0) {
      parts[i] = part.replace(/\[([1-9]\d?)\](?!\()/g, (full, num) => {
        const index = Number(num);
        if (index < 1 || index > maxCitations) return full;
        return `<button type="button" class="citation-badge" data-citation-index="${index}" aria-label="查看引用来源 ${index}">[${index}]</button>`;
      });
    }
  }
  return parts.join('');
}

function computeLinksSignature(links) {
  if (!links) return '';
  const keys = Object.keys(links).sort();
  let signature = '';
  for (const key of keys) {
    const link = links[key];
    signature += `${key}:${link?.href || ''}:${link?.title || ''};`;
  }
  return signature;
}

const MAX_BLOCK_CACHE = 400;

/** 按顶层块渲染 Markdown，只缓存稳定且经过消毒的块。 */
export function createMarkdownBlockRenderer(sanitizeBlock) {
  const blockCache = new Map();

  return function renderBlocks(text, { completed = true, maxCitations = 0 } = {}) {
    if (!text) return [];

    const tokens = markdown.lexer(escapeHtml(text));
    const contentTokens = tokens.filter((token) => token.type !== 'space' && token.type !== 'def');
    if (contentTokens.length === 0) return [];

    const linksSig = computeLinksSignature(tokens.links);
    const blocks = [];
    for (let index = 0; index < contentTokens.length; index++) {
      const token = contentTokens[index];
      const shouldCache = completed || index < contentTokens.length - 1;
      const cacheKey = `${token.raw}::${linksSig}::c${maxCitations}`;
      let html = shouldCache ? blockCache.get(cacheKey) : undefined;

      if (html === undefined) {
        const blockTokens = [token];
        blockTokens.links = tokens.links;
        // 分开调用 lexer 和 parser 时需要显式运行高亮扩展。
        markdown.walkTokens(blockTokens, markdown.defaults.walkTokens);
        const rendered = wrapCodeBlocks(markdown.parser(blockTokens));
        html = sanitizeBlock(linkifyCitations(rendered, maxCitations));

        if (shouldCache && blockCache.size >= MAX_BLOCK_CACHE) {
          blockCache.delete(blockCache.keys().next().value);
        }
      } else {
        blockCache.delete(cacheKey);
      }

      if (shouldCache) blockCache.set(cacheKey, html);
      if (html.trim()) blocks.push(html);
    }
    return blocks;
  };
}
