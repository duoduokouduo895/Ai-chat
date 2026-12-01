import assert from 'node:assert/strict';
import { createMarkdownBlockRenderer } from '../src/utils/markdownBlocks.mjs';

const renderBlocks = createMarkdownBlockRenderer((html) => html);

assert.deepEqual(renderBlocks(''), []);

const blocks = renderBlocks('# 标题\n\n段落 [链接][1]\n\n```js\nconst a = 1;\n```\n\n- a\n- b\n\n[1]: https://example.com');
assert.equal(blocks.length, 4);
assert.match(blocks[0], /^<h1>/);
assert.match(blocks[1], /href="https:\/\/example.com"/, 'reference links resolve across blocks');
assert.match(blocks[2], /<span class="code-language">js<\/span>/);
assert.match(blocks[2], /<pre><code class="hljs language-js">/);
assert.match(blocks[2], /<span class="hljs-keyword">const<\/span>/, 'code is syntax highlighted');
assert.match(blocks[3], /^<ul>/);

// 代码中的特殊字符只转义一次
const [code] = renderBlocks('```js\nif (a < b && s === "x") {}\n```');
assert.match(code, /a &lt; b &amp;&amp; s/);
assert.doesNotMatch(code, /&amp;lt;|&amp;amp;|&amp;quot;/);

const [inline] = renderBlocks('用 `a<b && "c"` 比较');
assert.match(inline, /<code>a&lt;b &amp;&amp; &quot;c&quot;<\/code>/);

// 原始 HTML 仍被当作文本
const [raw] = renderBlocks('<img src=x onerror=alert(1)>');
assert.doesNotMatch(raw, /<img/);

// 无语言与未知语言的代码块
const [plain] = renderBlocks('```\nplain\n```');
assert.match(plain, /<span class="code-language">text<\/span>/);
assert.match(plain, /<pre><code class="hljs">/);
const [unknown] = renderBlocks('```nosuchlang\nx < y\n```');
assert.match(unknown, /x &lt; y/);

// 流式追加只改变最后一个块，前面的块字符串保持不变
let sanitizeCalls = 0;
const renderStream = createMarkdownBlockRenderer((html) => {
  sanitizeCalls++;
  return html;
});
const before = renderStream('第一段\n\n第二段正在', { completed: false });
assert.equal(sanitizeCalls, 2);
const after = renderStream('第一段\n\n第二段正在输出', { completed: false });
assert.equal(sanitizeCalls, 3);
assert.equal(before.length, 2);
assert.equal(after[0], before[0]);
assert.notEqual(after[1], before[1]);

// 未闭合的代码块仍然是一个块
const open = renderBlocks('说明\n\n```py\nprint(1)\n', { completed: false });
assert.equal(open.length, 2);
assert.match(open[1], /<pre><code class="hljs language-py">/);

// 行内引用角标仅转换有效来源编号，跳过代码与链接内部
const citationText = '结论依据 [1][2]，越界 [9] 与 `arr[1]` 和 [[1]](https://example.com)';
const [cited] = renderBlocks(citationText, { maxCitations: 2 });
assert.match(cited, /data-citation-index="1"[^>]*>\[1\]<\/button>/);
assert.match(cited, /data-citation-index="2"[^>]*>\[2\]<\/button>/);
assert.match(cited, /越界 \[9\]/);
assert.match(cited, /<code>arr\[1\]<\/code>/);
assert.match(cited, /<a href="https:\/\/example\.com">\[1\]<\/a>/);
const [uncited] = renderBlocks(citationText);
assert.match(uncited, /结论依据 \[1\]\[2\]/);
assert.doesNotMatch(uncited, /data-citation-index/);

console.log('markdownBlocks tests passed');
