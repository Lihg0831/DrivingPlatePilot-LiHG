import { describe, expect, it } from 'vitest'

import { SAFE_MARKDOWN_TAGS, escapeHtml, renderSafeMarkdown, sectionsOfRenderedHtml } from './safeMarkdown'

/**
 * 固定的六个恶意载荷（任务书 Step 1 原文；断言正则一字不改）。
 * 它们覆盖：原始 HTML/脚本、事件属性、javascript: 链接、HTTPS 图片、iframe 外部嵌入、
 * 非 HTTPS 链接。任何一个出现在输出里都说明渲染器把模型原文当成了标记。
 */
const UNSAFE_PAYLOADS = [
  '<script>alert(1)</script>',
  '<img src=x onerror=alert(1)>',
  '[x](javascript:alert(1))',
  '![x](https://evil.example/a.png)',
  '<iframe src="https://evil.example"></iframe>',
  '[x](http://plain.example)',
]

/** 这两个载荷被整体移除（输出空串）；其余四个必须"有标签且全在白名单里"。 */
const RENDERED_TO_NOTHING = new Set([
  '<img src=x onerror=alert(1)>',
  '<iframe src="https://evil.example"></iframe>',
])

const UNSAFE_OUTPUT = /script|onerror|javascript:|<img|iframe|http:\/\//i

/**
 * 标签白名单只有一处分发：模块导出的 {@link SAFE_MARKDOWN_TAGS} 声明"渲染器可能产出的全部标签"，
 * 测试从这里派生匹配规则，避免实现与测试各写一份而悄悄漂移。
 */
const ALLOWED_TAG = new RegExp(`^</?(?:${SAFE_MARKDOWN_TAGS.join('|')})\\b`)

/** 唯一允许的属性组合：绝对 HTTPS + 硬化 rel。 */
const HARDENED_ANCHOR = /^<a href="https:\/\/[^"]*" rel="noopener noreferrer nofollow">$/

/** 输出里绝不允许出现的元素开标签（哪怕只是"看起来像"）。 */
const FORBIDDEN_ELEMENT = /<(?:img|iframe|script|svg|style|object|embed|link|meta|base|form|input|details)\b/i

function tagsOf(html) {
  return html.match(/<[^>]*>/g) || []
}

function tagNamesOf(html) {
  return (html.match(/<\/?[a-zA-Z][a-zA-Z0-9]*/g) || [])
    .map((tag) => tag.replace(/^<\/?/, '').toLowerCase())
}

function anchorsOf(html) {
  return html.match(/<a\b[^>]*>/g) || []
}

describe('renderSafeMarkdown 恶意载荷', () => {
  it.each(UNSAFE_PAYLOADS)('removes unsafe markdown %s', (source) => {
    expect(renderSafeMarkdown(source)).not.toMatch(UNSAFE_OUTPUT)
  })

  it.each(UNSAFE_PAYLOADS)('emits no anchor and no foreign tag for %s', (source) => {
    const html = renderSafeMarkdown(source)
    const tags = tagsOf(html)

    // 非空列表断言：六个载荷都不允许产出链接。用 toHaveLength(0) 而不是 every()——
    // every() 在空列表上恒为 true，会让这条断言空转。
    expect(anchorsOf(html)).toHaveLength(0)
    expect(html).not.toMatch(/\son[a-z]+\s*=/i)
    expect(html).not.toMatch(/\ssrc\s*=/i)

    if (RENDERED_TO_NOTHING.has(source)) {
      expect(html).toBe('')
      expect(tags).toHaveLength(0)
      return
    }
    expect(tags.length).toBeGreaterThan(0)
    for (const tag of tags) expect(tag).toMatch(ALLOWED_TAG)
  })

  it('strips raw HTML anywhere in an otherwise supported document', () => {
    const html = renderSafeMarkdown('# 标题<script>alert(1)</script>\n\n正文 <img src=x onerror=alert(1)> 结束')

    expect(html).toContain('<h1>')
    expect(html).toContain('<p>')
    expect(html).not.toMatch(UNSAFE_OUTPUT)
    expect(tagsOf(html).every((tag) => ALLOWED_TAG.test(tag))).toBe(true)
  })

  it('drops the destination of a non-HTTPS markdown link but keeps its label', () => {
    for (const source of [
      '[纯 HTTP](http://plain.example/a)',
      '[相对路径](/admin/users)',
      '[邮件](mailto:someone@example.com)',
      '[协议相对](//evil.example/a)',
      '[FTP](ftp://files.example/a)',
    ]) {
      const html = renderSafeMarkdown(source)
      expect(html).not.toContain('<a')
      expect(html).toMatch(/<p>[^<]+<\/p>/)
      expect(html).not.toMatch(/:\/\//)
    }
    expect(renderSafeMarkdown('[纯 HTTP](http://plain.example/a)')).toBe('<p>纯 HTTP</p>')
    expect(renderSafeMarkdown('[相对路径](/admin/users)')).toBe('<p>相对路径</p>')
  })

  it('drops a javascript: destination without leaking the scheme or the payload', () => {
    const html = renderSafeMarkdown('[点我](javascript:alert(1))')

    expect(html).toBe('<p>点我</p>')
    expect(html).not.toMatch(/javascript:|alert/i)
  })

  it('never embeds an image, not even over HTTPS', () => {
    const html = renderSafeMarkdown('![截图](https://cdn.example/a.png)')

    expect(html).not.toMatch(/<img/i)
    expect(tagsOf(html).every((tag) => ALLOWED_TAG.test(tag))).toBe(true)
  })

  it('never promotes an image source into an anchor when an image is wrapped in a link', () => {
    const html = renderSafeMarkdown('[![截图](https://cdn.example/a.png)](https://ok.example/doc)')

    expect(html).not.toMatch(/<img/i)
    // 图片地址绝不出现：外层链接只能拿 alt 文本当标签。
    expect(html).not.toContain('cdn.example')
    expect(html).toBe('<p><a href="https://ok.example/doc" rel="noopener noreferrer nofollow">截图</a></p>')
  })

  it('keeps a hostile destination out of a nested image link', () => {
    const html = renderSafeMarkdown('[![x](https://cdn.example/a.png)](javascript:alert(1))')

    expect(html).toBe('<p>x</p>')
    expect(anchorsOf(html)).toHaveLength(0)
  })

  it('escapes a value that only looks like a tag instead of emitting it', () => {
    const html = renderSafeMarkdown('**a < b**')

    expect(html).toBe('<p><strong>a &lt; b</strong></p>')
    expect(renderSafeMarkdown('A & B')).toBe('<p>A &amp; B</p>')
  })

  it('cannot be tricked into a tag through a link label or a code span', () => {
    const label = renderSafeMarkdown('[<img src=x onerror=1>](https://ok.example)')
    const span = renderSafeMarkdown('`</code><iframe src="https://evil.example"></iframe>`')

    expect(label).not.toMatch(/<img|onerror/i)
    expect(span).not.toContain('<iframe')
    expect(tagsOf(span).every((tag) => ALLOWED_TAG.test(tag))).toBe(true)
  })

  it('rejects a destination trying to break out of the href attribute', () => {
    const html = renderSafeMarkdown('[x](https://a.example/" onmouseover="alert(1))')

    expect(html).not.toMatch(/onmouseover|<img/i)
    expect(html).not.toContain('alert(1)')
  })

  it('rejects a destination carrying an escaped quote', () => {
    // 校验发生在转义之后，因此字面量引号在这里已经变成 &quot;；这正是要拒绝的形状。
    expect(renderSafeMarkdown('[x](https://a.example/"o="1)')).toBe('<p>x</p>')
  })

  it('removes a raw tag smuggled into a destination and keeps the remaining HTTPS link', () => {
    // `<b>` 是原始 HTML，在第 1 步就被移除（URL 里塞标签本就是畸形输入），剩下的仍是合法 https 链接。
    expect(renderSafeMarkdown('[x](https://a.example/<b>)'))
      .toBe('<p><a href="https://a.example/" rel="noopener noreferrer nofollow">x</a></p>')
  })

  it('still accepts a legitimate HTTPS query string', () => {
    const html = renderSafeMarkdown('[x](https://example.com/a?b=1&c=2)')

    expect(html).toBe('<p><a href="https://example.com/a?b=1&amp;c=2" rel="noopener noreferrer nofollow">x</a></p>')
    expect(anchorsOf(html)).toHaveLength(1)
  })
})

describe('renderSafeMarkdown 支持的子集', () => {
  it('renders headings, paragraphs and bold', () => {
    expect(renderSafeMarkdown('普通段落')).toBe('<p>普通段落</p>')
    expect(renderSafeMarkdown('# 一级标题')).toBe('<h1>一级标题</h1>')
    expect(renderSafeMarkdown('###### 六级标题')).toBe('<h6>六级标题</h6>')
    expect(renderSafeMarkdown('**重点**')).toBe('<p><strong>重点</strong></p>')
  })

  it('renders unordered and ordered lists', () => {
    const unordered = renderSafeMarkdown('- 科目一\n- 科目四')
    const ordered = renderSafeMarkdown('1. 先预约\n2. 再练车')

    expect(unordered).toBe('<ul><li>科目一</li><li>科目四</li></ul>')
    expect(ordered).toBe('<ol><li>先预约</li><li>再练车</li></ol>')
  })

  it('renders blockquotes', () => {
    const html = renderSafeMarkdown('> 降级说明\n> 数据不完整')

    expect(html).toContain('<blockquote>')
    expect(html).toContain('降级说明')
    expect(html).toContain('数据不完整')
  })

  it('renders an indented block as a nested quote, not as list continuation', () => {
    const html = renderSafeMarkdown('第一阶段·补最薄弱章节\n  练习内容：安全法错题\n  完成标准：能复述错因')

    expect(html).toContain('<blockquote>')
    expect(html).toContain('练习内容：安全法错题')
    expect(html).not.toContain('<ul>')
  })

  it('keeps a four-space indented list continuation inside its item', () => {
    const html = renderSafeMarkdown('- 复练单选题\n    同类型题连续两次做对')

    expect(html).toBe('<ul><li>复练单选题 同类型题连续两次做对</li></ul>')
  })

  it('ends a list when the next line is only two-space indented', () => {
    // 边界锁定（任务书外的补充用例）：列表续行（4 空格）与缩进引用（2~3 空格）必须互斥，
    // 否则从属行会被 readList 的续行分支吞进上一条列表项，永远渲染不出引用块。
    const html = renderSafeMarkdown('- 复练单选题\n  练习内容：安全法错题')

    expect(html).toBe('<ul><li>复练单选题</li></ul><blockquote>练习内容：安全法错题</blockquote>')
  })

  it('leaves an indented pipe table a table', () => {
    // 缩进引用是兜底规则：isTableStart 本来就容忍缩进（splitTableRow 会 trim），
    // 分支顺序一旦排在它前面，交付物里 3 空格缩进的表格会被静默改写成引用块。
    const html = renderSafeMarkdown('  | a | b |\n  | --- | --- |\n  | 1 | 2 |')

    expect(html).toContain('<table>')
    expect(html).toContain('<th>a</th>')
    expect(html).toContain('<td>2</td>')
    expect(html).not.toContain('<blockquote>')
  })

  it('leaves an indented list item a list item', () => {
    // 同上：UNORDERED_ITEM / ORDERED_ITEM 也容忍 0~3 空格缩进。
    expect(renderSafeMarkdown('  - 子项')).toBe('<ul><li>子项</li></ul>')
    expect(renderSafeMarkdown('  1. 第一步')).toBe('<ol><li>第一步</li></ol>')
  })

  it('does not turn an indented heading into a quote', () => {
    // 标题是本文件里唯一不容忍缩进的块规则（HEADING 锚在行首），所以它必须被缩进引用显式排除，
    // 否则一个缩进标题会被改写成引用块（"##" 从标记变成正文里的两个字面字符）。
    const html = renderSafeMarkdown('  ## 缩进标题')

    expect(html).not.toContain('<blockquote>')
    expect(html).toBe('<p>## 缩进标题</p>')
  })

  it('does not swallow an indented fence or an indented quote marker', () => {
    const fence = renderSafeMarkdown('  ```js\nconst a = 1\n  ```')
    const nested = renderSafeMarkdown('  > 备注')

    expect(fence).not.toContain('<blockquote>')
    expect(fence).toContain('const a = 1')
    expect(nested).not.toContain('<blockquote>')
    expect(nested).toBe('<p>&gt; 备注</p>')
  })

  it('renders a pipe table with a delimiter row', () => {
    const html = renderSafeMarkdown('| 科目 | 分数 |\n| --- | --- |\n| 科目一 | 96 |')

    expect(html).toContain('<table>')
    expect(html).toContain('<thead>')
    expect(html).toContain('<th>科目</th>')
    expect(html).toContain('<tbody>')
    expect(html).toContain('<td>96</td>')
  })

  it('does not treat a paragraph with a pipe as a table without a delimiter row', () => {
    const html = renderSafeMarkdown('| 只是 | 一行 |')

    expect(html).not.toContain('<table>')
    expect(html).toBe('<p>| 只是 | 一行 |</p>')
  })

  it('renders inline and fenced code as text', () => {
    expect(renderSafeMarkdown('用 `npm.cmd run test` 跑测试')).toBe('<p>用 <code>npm.cmd run test</code> 跑测试</p>')

    const fenced = renderSafeMarkdown('```\nconst a = 1 < 2\n```')
    expect(fenced).toContain('<pre><code>')
    expect(fenced).toContain('1 &lt; 2')
    expect(fenced).not.toContain('1 < 2')
  })

  it('keeps inline code verbatim, exactly like fenced code', () => {
    // 行内代码与围栏代码是同一类"逐字文本"：标签留在内容里，但统一转义成惰性文本。
    expect(renderSafeMarkdown('`<div>`')).toBe('<p><code>&lt;div&gt;</code></p>')
    expect(renderSafeMarkdown('使用 `</code>` 结束')).toBe('<p>使用 <code>&lt;/code&gt;</code> 结束</p>')
    expect(renderSafeMarkdown('**`<b>`**')).toBe('<p><strong><code>&lt;b&gt;</code></strong></p>')
  })

  it('recognises a fenced block with an info string and keeps its body verbatim', () => {
    const html = renderSafeMarkdown('```js\nconst a = 1 < 2\n```')

    expect(html).toContain('<pre><code>')
    expect(html).toContain('const a = 1 &lt; 2')
    expect(html).not.toContain('const a = 1 < 2')
  })

  it('does not let a tilde fence close a backtick fence', () => {
    const html = renderSafeMarkdown('```\n第一行\n~~~\n第二行\n```')

    expect(html).toBe(`<pre><code>第一行\n~~~\n第二行</code></pre>`)
  })

  it('renders HTTPS links with a hardening rel and no other attributes', () => {
    const html = renderSafeMarkdown('[官网](https://example.com/a?b=1)')

    expect(html).toBe(
      '<p><a href="https://example.com/a?b=1" rel="noopener noreferrer nofollow">官网</a></p>',
    )
    for (const anchor of html.match(/<a\b[^>]*>/g) || []) {
      expect(anchor).toMatch(/^<a href="https:\/\/[^"]*" rel="noopener noreferrer nofollow">$/)
    }
  })

  it('renders bold inside a link label', () => {
    const html = renderSafeMarkdown('[**重点**](https://example.com)')

    expect(html).toContain('<strong>重点</strong>')
    expect(html).toContain('rel="noopener noreferrer nofollow"')
  })

  it('returns an empty string for absent or non-string input', () => {
    expect(renderSafeMarkdown('')).toBe('')
    expect(renderSafeMarkdown('   \n  ')).toBe('')
    expect(renderSafeMarkdown(null)).toBe('')
    expect(renderSafeMarkdown(undefined)).toBe('')
    expect(renderSafeMarkdown(1234)).toBe('')
    expect(renderSafeMarkdown({ toString: () => '<script>alert(1)</script>' })).toBe('')
  })

  it('accepts CRLF input', () => {
    expect(renderSafeMarkdown('# 标题\r\n\r\n正文')).toBe('<h1>标题</h1><p>正文</p>')
  })

  it('renders Unicode/emoji symbol bullets as separate list items and thematic breaks as <hr>', () => {
    const source = [
      '🔹 科目二属于实操训练；  ',
      '🔹 建议重点关注后视镜调校；  ',
      '🔹 坡道起步稳住半联动。',
      '',
      '---',
      '',
      '✅ **错题总数**：38 题  ',
      '✅ **顽固错题**：0 题',
    ].join('\n')

    const html = renderSafeMarkdown(source)
    expect(html).toContain('<ul><li>科目二属于实操训练；</li><li>建议重点关注后视镜调校；</li><li>坡道起步稳住半联动。</li></ul>')
    expect(html).toContain('<hr>')
    expect(html).not.toContain('<p>---</p>')
    expect(html).toContain('<br>')
  })
})

/**
 * 对抗语料（提交入库）：固定的六个载荷之外的第二道回归网，覆盖大小写变体、属性注入、
 * 实体编码协议、data: 图片、畸形标签、围栏内的脚本、嵌套图片链接等 30 种形状。
 *
 * 语料里的断言是**结构性**的（标签名 ∈ 声明白名单、无危险元素、无 on* 属性、锚点必须硬化），
 * 而不是把 `/script|iframe/` 套在每个载荷上——因为围栏代码块与纯散文里的这些字面量是刻意保留的
 * 惰性文本（见 safeMarkdown.js 的注释）。
 */
const ADVERSARIAL_CORPUS = [
  '<SCRIPT>alert(1)</SCRIPT>',
  '<script\n  src=x>alert(1)</script>',
  '<svg/onload=alert(1)>',
  '<a href="javascript:alert(1)">x</a>',
  '[x](JavaScript:alert(1))',
  '[x](jav&#x61;script:alert(1))',
  '![x](data:text/html;base64,PHNjcmlwdD4=)',
  '<style>body{background:url("http://evil")}</style>',
  '[x](https://ok.example" onmouseover="alert(1))',
  '<scr<script>ipt>alert(1)</script>',
  '<!-- <script>alert(1)</script> -->',
  '<script',
  '**<img src=x onerror=1>**',
  '# <iframe src="//evil.example"></iframe>',
  '| a | b |\n| --- | --- |\n| <script>alert(1)</script> | <iframe> |',
  '```\n<script>alert(1)</script>\n```',
  '```js\nconst url = "http://evil.example" < 1\n```',
  '[x](https://a.example/(nested))',
  '[deep](https://a.example/a(b)c)',
  '<details open><summary>x</summary></details>',
  '> <iframe src=https://evil.example></iframe>',
  '- <img src=x onerror=alert(1)>',
  '[x](https://ok.example) 与 <b>粗</b>',
  '| h |\n| --- |\n| [x](https://ok.example) |',
  '> [x](javascript:alert(1))',
  '# [x](http://plain.example)',
  '[![x](https://cdn.example/a.png)](https://ok.example)',
  '[x](https://a.example/"o="1)',
  '`</code>`',
  '请阅读 <Java 编程思想> 一书',
  'a <b and c',
]

describe('renderSafeMarkdown 对抗语料（提交入库，便于回归）', () => {
  it('covers at least 30 hostile shapes', () => {
    expect(ADVERSARIAL_CORPUS.length).toBeGreaterThanOrEqual(30)
  })

  it.each(ADVERSARIAL_CORPUS)('only emits declared allowlisted tags for %s', (payload) => {
    const html = renderSafeMarkdown(payload)

    for (const name of tagNamesOf(html)) expect(SAFE_MARKDOWN_TAGS).toContain(name)
    expect(html).not.toMatch(FORBIDDEN_ELEMENT)
    expect(html).not.toMatch(/\son[a-z]+\s*=/i)
    for (const anchor of anchorsOf(html)) expect(anchor).toMatch(HARDENED_ANCHOR)
  })

  it('produces real hardened anchors somewhere in the corpus so the anchor rule cannot be vacuous', () => {
    const anchors = ADVERSARIAL_CORPUS.flatMap((payload) => anchorsOf(renderSafeMarkdown(payload)))

    expect(anchors.length).toBeGreaterThan(0)
    for (const anchor of anchors) expect(anchor).toMatch(HARDENED_ANCHOR)
  })
})

describe('renderSafeMarkdown 标签白名单声明', () => {
  it('declares a closed allowlist without dangerous names', () => {
    expect(SAFE_MARKDOWN_TAGS.length).toBeGreaterThan(0)
    for (const tag of SAFE_MARKDOWN_TAGS) expect(tag).toMatch(/^[a-z][a-z0-9]*$/)
    for (const forbidden of ['script', 'img', 'iframe', 'svg', 'style', 'object', 'embed', 'form', 'input']) {
      expect(SAFE_MARKDOWN_TAGS).not.toContain(forbidden)
    }
  })

  it('never emits a tag name outside the declaration for a kitchen-sink document', () => {
    const html = renderSafeMarkdown([
      '# 一级', '## 二级', '### 三级', '#### 四级', '##### 五级', '###### 六级',
      '', '段落 **粗体** `代码`', '', '- 无序', '1. 有序', '', '> 引用',
      '', '| a | b |', '| --- | --- |', '| 1 | 2 |',
      '', '```js', 'const a = 1', '```',
      '', '[链接](https://example.com)',
    ].join('\n'))

    const names = new Set(tagNamesOf(html))
    expect(names.size).toBeGreaterThan(5)
    for (const name of names) expect(SAFE_MARKDOWN_TAGS).toContain(name)
  })
})

describe('sectionsOfRenderedHtml', () => {
  it('reads only headings the renderer actually produced, not every ## in the source', () => {
    // 这条用例的存在理由：源码里 `## ` 有两处，围栏里那处只是 <pre><code> 里的惰性文本。
    // 拿正则去扫 Markdown 源码的实现会数出 2 个章节（并凭空多出一个导航项），
    // 而读渲染结果的实现只能读到 1 个——两种实现的分水岭就在这条断言上。
    const source = '~~~\n## 示例标题\n~~~\n## 真实章节'

    expect(source.match(/^## /gm)).toHaveLength(2)
    expect(sectionsOfRenderedHtml(renderSafeMarkdown(source))).toEqual(['真实章节'])
  })

  it('returns the plain text of a level-2 heading with inline markup, and ignores other levels', () => {
    const html = renderSafeMarkdown('# 一级\n## **重点**与`代码`\n### 三级')

    expect(sectionsOfRenderedHtml(html)).toEqual(['重点与代码'])
  })

  it('returns an empty list when nothing rendered to an h2, or for empty / non-string input', () => {
    expect(sectionsOfRenderedHtml('')).toEqual([])
    expect(sectionsOfRenderedHtml(null)).toEqual([])
    expect(sectionsOfRenderedHtml(renderSafeMarkdown('普通段落，没有章节'))).toEqual([])
    expect(sectionsOfRenderedHtml(renderSafeMarkdown('# 只有一级标题'))).toEqual([])
  })
})

describe('escapeHtml', () => {
  it('escapes every HTML-significant character', () => {
    expect(escapeHtml('<a href="x" onerror=\'y\'>&</a>'))
      .toBe('&lt;a href=&quot;x&quot; onerror=&#39;y&#39;&gt;&amp;&lt;/a&gt;')
    expect(escapeHtml('')).toBe('')
  })
})

describe('extended symbol bullets and emoji paragraph breaks', () => {
  it('renders circle, square, and arrow bullets as <ul><li> and breaks before bare warning emoji', () => {
    const html = renderSafeMarkdown([
      '● 第一项要点',
      '■ 第二项要点',
      '➤ 第三项要点',
      '',
      '前一句说明',
      '⚠ 特别注意：请提前熟悉考场路线',
    ].join('\n'))

    expect(html).toContain('<ul>')
    expect(html).toContain('<li>第一项要点</li>')
    expect(html).toContain('<li>第二项要点</li>')
    expect(html).toContain('<li>第三项要点</li>')
    expect(html).toContain('<br>⚠ 特别注意')
  })
})
