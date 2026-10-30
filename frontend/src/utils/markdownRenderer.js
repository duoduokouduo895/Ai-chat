// 按需加载：marked、highlight.js、DOMPurify 及代码主题样式只在需要渲染 AI 回复时下载
import DOMPurify from 'dompurify';
import 'highlight.js/styles/atom-one-dark.css';
import { escapeHtml, markdown, renderMarkdownBlocks, wrapCodeBlocks } from './markdownBlocks.mjs';

function isSafeUrl(value) {
  const normalized = value.trim().toLowerCase();
  return normalized.startsWith('http://') ||
    normalized.startsWith('https://') ||
    normalized.startsWith('mailto:') ||
    normalized.startsWith('/') ||
    normalized.startsWith('#');
}

DOMPurify.addHook('afterSanitizeAttributes', (node) => {
  if (node.nodeName === 'A') {
    const href = node.getAttribute('href');
    if (href && !isSafeUrl(href)) {
      node.removeAttribute('href');
    }
    if (node.hasAttribute('href')) {
      node.setAttribute('target', '_blank');
      node.setAttribute('rel', 'noopener noreferrer');
    }
  }
});

const SANITIZE_OPTIONS = {
  ALLOWED_TAGS: [
    'a', 'b', 'blockquote', 'br', 'button', 'code', 'div', 'em', 'h1', 'h2', 'h3', 'h4', 'h5',
    'h6', 'hr', 'li', 'ol', 'p', 'pre', 'span', 'strong', 'table', 'tbody', 'td', 'th',
    'thead', 'tr', 'ul'
  ],
  ALLOWED_ATTR: ['class', 'data-copy-code', 'href', 'rel', 'target', 'type'],
  FORBID_ATTR: [/^on/i]
};

const MAX_BLOCK_CACHE = 400;
const blockCache = new Map();

function getCachedBlock(key) {
  if (!blockCache.has(key)) return null;
  const value = blockCache.get(key);
  blockCache.delete(key);
  blockCache.set(key, value);
  return value;
}

function setCachedBlock(key, value) {
  if (blockCache.size >= MAX_BLOCK_CACHE) {
    const oldestKey = blockCache.keys().next().value;
    blockCache.delete(oldestKey);
  }
  blockCache.set(key, value);
}

function computeLinksSignature(links) {
  if (!links) return '';
  const keys = Object.keys(links).sort();
  if (keys.length === 0) return '';
  let sig = '';
  for (const k of keys) {
    const item = links[k];
    sig += `${k}:${item?.href || ''}:${item?.title || ''};`;
  }
  return sig;
}

/** 渲染并消毒 Markdown，按顶层块返回 HTML 字符串数组。支持块级 LRU 缓存以加速流式生成。 */
export function renderSafeMarkdownBlocks(text, { completed = true } = {}) {
  if (!text) return [];

  const tokens = markdown.lexer(escapeHtml(text));
  const contentTokens = [];
  for (const token of tokens) {
    if (token.type !== 'space' && token.type !== 'def') {
      contentTokens.push(token);
    }
  }

  if (contentTokens.length === 0) return [];

  const linksSig = computeLinksSignature(tokens.links);
  const blocks = [];

  for (let i = 0; i < contentTokens.length; i++) {
    const token = contentTokens[i];
    const isLast = i === contentTokens.length - 1;
    const shouldCache = completed || !isLast;
    const cacheKey = `${token.raw}::${linksSig}`;

    if (shouldCache) {
      const cached = getCachedBlock(cacheKey);
      if (cached !== null) {
        if (cached.trim()) blocks.push(cached);
        continue;
      }
    }

    // 仅对未命中的块执行 walkTokens、parser、代码外层包装和消毒
    markdown.walkTokens([token], markdown.defaults.walkTokens);
    const single = [token];
    single.links = tokens.links;
    const html = markdown.parser(single);
    const wrapped = wrapCodeBlocks(html);
    const sanitized = DOMPurify.sanitize(wrapped, SANITIZE_OPTIONS);

    if (shouldCache) {
      setCachedBlock(cacheKey, sanitized);
    }

    if (sanitized.trim()) {
      blocks.push(sanitized);
    }
  }

  return blocks;
}
