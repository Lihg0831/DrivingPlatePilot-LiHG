/**
 * 严格安全 Markdown 子集渲染器（任务 18）。
 *
 * <p><b>为什么必须是子集</b>：{@code delivery} 是模型直接产出的文本，渲染它等于把不可信内容放进
 * DOM。因此这里既不用第三方 Markdown 库（它们默认接受原始 HTML、图片与任意协议），也不做
 * "先渲染再清洗"的黑名单过滤——黑名单永远漏。</p>
 *
 * <p><b>结构：先 escape，再对受控 token 生成标签</b>（三步，顺序不可交换）：</p>
 * <ol>
 *   <li>{@link stripRawHtml}：原始 HTML（标签、注释、CDATA、声明，以及未闭合的标签残片）不属于本
 *       子集，直接从源码里<strong>移除</strong>，而不是"转义后留在文本里"。注意固定的六个恶意载荷
 *       断言禁止输出出现 {@code script}/{@code onerror}/{@code iframe} 等字面量，
 *       所以"转义成 {@code &lt;script&gt;}"并不满足要求。逐字文本是唯一例外
 *       （{@link stripRawHtmlDocument}）：围栏代码块与行内代码按定义要原样呈现，那里不删除标签，
 *       而是留给下一步统一转义——{@code &lt;div&gt;} 依旧只是惰性文本。</li>
 *   <li>{@link escapeHtml}：整份文本一次性转义 {@code & < > " '}。此步之后字符串里
 *       <strong>不存在</strong> {@code <} 或 {@code >}，任何后续步骤都不可能从模型文本里拼出一个
 *       标签或一个属性。</li>
 *   <li>分块 + 行内 token 化：只识别白名单 token（标题/段落/列表/引用/表格/代码/粗体/HTTPS 链接），
 *       每个标签都是本文件里的字面量常量，且都声明在 {@link SAFE_MARKDOWN_TAGS} 里；唯一被插进
 *       标签的数据是 {@code href}，它必须先过 {@link isSafeHttpsUrl}（只允许 {@code https:}，
 *       且不含空白/引号/尖括号/反引号/反斜杠，也不允许携带转义后的双引号），而且本身已是第 2 步
 *       转义后的文本，因此属性逃逸在结构上不可能。</li>
 * </ol>
 *
 * <p><b>支持的子集</b>：标题（{@code #}~{@code ######}）、段落、粗体（{@code **x**}）、无序/有序
 * 列表、引用（{@code >}，以及 2~3 空格 / Tab 缩进的"从属行"）、管道表格（必须带分隔行）、
 * 行内代码与围栏代码块（含 {@code ```js} 这类 info string）、HTTPS 链接
 * （带 {@code rel="noopener noreferrer nofollow"}）。</p>
 *
 * <p><b>禁止</b>：原始 HTML、脚本、事件属性、iframe、图片、外部嵌入、非 HTTPS 链接与相对链接。
 * 图片只保留 alt 文本（{@code [![alt](图片)](链接)} 也只把 alt 当外层链接的标签，图片地址绝不
 * 升格成锚点）；非 HTTPS 链接只保留标签文本，目标整体丢弃（绝不把 URL 降级成可见文本）。</p>
 */

/**
 * 渲染器可能产出的**全部**标签（声明白名单，单一真值来源）。
 *
 * <p>实现只为这里列出的标签生成标记；测试也从这里派生匹配规则，避免"实现里新增一个标签、
 * 测试的白名单没跟上"这种漂移。</p>
 */
export const SAFE_MARKDOWN_TAGS = Object.freeze([
  'p', 'h1', 'h2', 'h3', 'h4', 'h5', 'h6',
  'strong', 'code', 'pre', 'ul', 'ol', 'li', 'blockquote',
  'table', 'thead', 'tbody', 'tr', 'th', 'td', 'a', 'hr', 'br',
])

/** 转义表：五个字符覆盖标签、属性与文本三种逃逸面。 */
const HTML_ESCAPES = Object.freeze({
  '&': '&amp;',
  '<': '&lt;',
  '>': '&gt;',
  '"': '&quot;',
  "'": '&#39;',
})

/**
 * 原始 HTML 的移除规则（按顺序应用）：
 * 注释/CDATA/声明/处理指令先于标签，避免 `<!-- -->` 里的 `>` 篡改标签边界。
 *
 * <p><b>故意从宽</b>：`<` 后面只要跟字母、`/`、`!` 或 `?` 就被当成原始 HTML，一直删到下一个 `>`。
 * 代价是"看起来像标签"的散文也会被吃掉：`请阅读 <Java 编程思想> 一书` → `请阅读  一书`；
 * 未闭合时（`a <b and c`）则从 `<` 起删掉本行剩余内容。这是刻意的取舍——原始 HTML 不在支持子集内，
 * 误判只损失文本，误留则可能执行。</p>
 */
const RAW_HTML_PATTERNS = Object.freeze([
  /<!--[\s\S]*?-->/g,
  /<!\[CDATA\[[\s\S]*?\]\]>/g,
  /<![^>]*>/g,
  /<\?[^>]*>/g,
  /<\/?[a-zA-Z][^>]*>/g,
])

/** 未闭合的标签残片（`<script` 之后再没有 `>`）：同样是原始 HTML，从 `<` 起丢弃本行剩余内容。 */
const UNTERMINATED_TAG = /<\/?[a-zA-Z][\s\S]*$/

const HEADING = /^(#{1,6})\s+(.*?)\s*$/
/** 开围栏：` ``` ` 与 `~~~` 都算，允许 info string（```js / ```json）。 */
const FENCE_MARKER = /^(`{3,}|~{3,})(.*)$/
/** 闭围栏候选：整行只有围栏字符（后面最多空白）。 */
const FENCE_CLOSER = /^(`{3,}|~{3,})\s*$/
const BLOCKQUOTE = /^&gt;\s?(.*)$/

/**
 * 缩进引用块（1 个 Tab 或 2~3 个空格）：Markdown 的"嵌套内容"写法，用于渲染交付物里
 * 「练习内容 / 时长档位 / 完成标准」这类从属行。缩进在输出里被吃掉——引用块的语义就是"从属内容"，
 * 保留前导空格只会让文本在 HTML 里多出无意义的空白。
 *
 * <p>与 {@link LIST_CONTINUATION}（4 空格）必须显式区分：4 空格缩进在列表里是<em>续行</em>，
 * 2~3 空格才是引用。两条规则一旦重叠，列表续行会被误判成引用块（或反之，从属行被吞进列表项）。</p>
 *
 * <p>本规则只输出白名单里的 {@code blockquote}，与 {@link BLOCKQUOTE} 走同一个读取函数形状：
 * 连续缩进行归成一个引用块，行内仍走 {@link renderInline}，因此缩进行的"内容"并没有获得任何额外权限。</p>
 *
 * <p>这只是一条<strong>形状</strong>规则；"这行到底该不该是引用块"由 {@link isIndentedBlockquote}
 * 决定（它还要排除"剥掉缩进后本身仍是块标记"的行与多行构造）。</p>
 */
const INDENTED_BLOCKQUOTE = /^(?:\t| {2,3})(\S.*)$/

const THEMATIC_BREAK = /^ {0,3}(?:-(?:\s*-){2,}|\*(?:\s*\*){2,}|_(?:\s*_){2,})\s*$/
const UNORDERED_ITEM = /^ {0,3}(?:[-*+•·▪▫▸▹◆◇♦●○■□➤]|🔹|🔸)\s+(.*)$/u
const ORDERED_ITEM = /^ {0,3}(\d{1,9})[.)]\s+(.*)$/
const PARAGRAPH_LINE_START_EMOJI = /^(?:✅|❌|⏳|📊|📈|📉|📌|💡|⚠️?|🎯|📝|🔍|👉)/u

/**
 * 列表续行：**4 空格及以上**才是续行。
 *
 * <p>这个边界必须与 {@link INDENTED_BLOCKQUOTE}（2~3 空格 / Tab）互补且**不相交**：{@link readList}
 * 对"不是列表项"的行只认这条规则，两条规则一旦重叠，交付物里的从属行要么被吞进上一条列表项
 * （本该是引用块却成了续行），要么把真正的续行误判成引用块。2~3 空格的行在这里不匹配，因此
 * {@link readList} 会就此结束列表，交回 {@link renderBlocks} 交给缩进引用块分支。</p>
 */
const LIST_CONTINUATION = /^ {4,}(\S.*)$/
const TABLE_DELIMITER_CELL = /^:?-{2,}:?$/

/**
 * 行内 token：嵌套图片链接、图片/链接、行内代码、粗体。链接目标允许一层配对的圆括号，因此
 * `[x](javascript:alert(1))` 会被整体识别（而不是在第一个 `)` 处截断留下残渣）；
 * 第一个分支必须排在前面，否则 `[![alt](图片)](链接)` 会被当成"标签为 `![alt` 的链接"，
 * 把图片地址升格成一个可点击的锚点。
 */
const INLINE_TOKEN = /(\[!\[[^\]]*\]\([^()]*(?:\([^()]*\)[^()]*)*\)\]\([^()]*(?:\([^()]*\)[^()]*)*\))|(!?\[[^\]]*\]\([^()]*(?:\([^()]*\)[^()]*)*\))|(`[^`]*`)|(\*\*(?:[^*]|\*(?!\*))+\*\*)/
const NESTED_IMAGE_LINK_TOKEN = /^\[!\[([^\]]*)\]\(([\s\S]*)\)\]\(([\s\S]*)\)$/
const IMAGE_TOKEN = /^!\[([^\]]*)\]\(([\s\S]*)\)$/
const LINK_TOKEN = /^\[([^\]]*)\]\(([\s\S]*)\)$/

/** 只允许绝对 https:，且不允许空白/引号/尖括号/反引号/反斜杠进入属性。 */
const SAFE_HTTPS_URL = /^https:\/\/[^\s"'<>`\\]+$/i

/**
 * 转义后的双引号实体：只可能来自目标里塞了字面量 `"`（合法 URL 必须百分号编码），一律拒绝。
 * `&#39;`/`&lt;`/`&gt;` 在双引号属性值是惰性的，且 `'` 在 URL 里合法，因此不拒绝。
 */
const ESCAPED_QUOTE = /&quot;/

/** 行内 token 的递归上限：嵌套不会无限展开。 */
const MAX_INLINE_DEPTH = 3

/** 转义所有 HTML 敏感字符；非字符串一律当空串（渲染器是纯函数，不猜类型）。 */
export function escapeHtml(value) {
  if (typeof value !== 'string' || value === '') return ''
  return value.replace(/[&<>"']/g, (character) => HTML_ESCAPES[character])
}

/**
 * 移除原始 HTML。移除而不是转义：本子集不渲染原始 HTML，而六个恶意载荷的固定断言要求这些
 * 字面量不出现在输出里。
 */
function stripRawHtml(source) {
  let text = source
  for (const pattern of RAW_HTML_PATTERNS) text = text.replace(pattern, '')
  return text.replace(UNTERMINATED_TAG, '')
}

/**
 * 开围栏识别：返回 `{character, length}` 或 null。CommonMark 规定反引号围栏的 info string 里不能再有
 * 反引号（否则那是行内代码），这里照办；`~~~` 与反引号互不通用（见 {@link closesFence}）。
 */
function opensFence(line) {
  const match = FENCE_MARKER.exec(line)
  if (!match) return null
  const marker = match[1]
  if (marker[0] === '`' && match[2].includes('`')) return null
  return { character: marker[0], length: marker.length }
}

/** 闭围栏：同种字符、长度不短于开启者、且整行没有别的内容。`~~~` 不能关掉反引号围栏。 */
function closesFence(line, opener) {
  const match = FENCE_CLOSER.exec(line)
  return match !== null && match[1][0] === opener.character && match[1].length >= opener.length
}

/**
 * 单行的原始 HTML 移除，逐字文本除外：行内代码（反引号片段）与围栏代码块一样必须原样呈现，
 * 先把反引号片段摘出来保护，其余部分才移除原始 HTML。被保护的内容随后统一转义，仍是惰性文本。
 */
function stripRawHtmlLine(line) {
  return line
    .split(/(`[^`]*`)/)
    .map((part) => (
      part.length > 1 && part.startsWith('`') && part.endsWith('`') ? part : stripRawHtml(part)
    ))
    .join('')
}

/**
 * 按行移除原始 HTML，但**逐字文本内部除外**：围栏代码块（含 info string 形式）与行内代码按定义
 * 就是原样呈现的文本，把 `<div>` 从示例里挖掉等于破坏示例。那里不删除标签，而是留给下一步统一转义
 * （`&lt;div&gt;`），依旧不会变成标记。围栏之外的原始 HTML 依旧整体移除。
 *
 * <p>围栏状态用与 {@link readFence} 相同的一对判定函数，保证"移除"与"渲染"两个阶段对
 * 同一份输入切出完全相同的代码块。</p>
 */
function stripRawHtmlDocument(source) {
  let fence = null
  return source
    .split(/\r?\n/)
    .map((line) => {
      if (fence) {
        if (closesFence(line, fence)) fence = null
        return line
      }
      const opener = opensFence(line)
      if (opener) {
        fence = opener
        return line
      }
      return stripRawHtmlLine(line)
    })
    .join('\n')
}

function isBlank(line) {
  return /^\s*$/.test(line)
}

function splitTableRow(line) {
  let text = String(line).trim()
  if (text.startsWith('|')) text = text.slice(1)
  if (text.endsWith('|')) text = text.slice(0, -1)
  return text.split('|').map((cell) => cell.trim())
}

function isTableStart(lines, index) {
  if (index + 1 >= lines.length) return false
  if (!lines[index].includes('|')) return false
  const delimiters = splitTableRow(lines[index + 1])
  if (delimiters.length === 0) return false
  return delimiters.every((cell) => TABLE_DELIMITER_CELL.test(cell))
}

/**
 * 缩进行是否归"缩进引用块"管。缩进引用是**兜底**规则，所以除了形状（2~3 空格 / Tab）还要满足：
 *
 * <ol>
 *   <li><b>剥掉缩进后不能再是单行块标记</b>：ATX 标题、围栏、{@code >} 引用。这三条规则都锚在行首，
 *       所以它们的缩进版本本来就<em>不是</em>块（渲染成惰性文本）；这里按"去掉缩进后的内容"判断，
 *       让它们保持原样，而不是被静默改写成引用块——否则一个缩进标题会变成引用块里的两个字面
 *       {@code ##}，一个缩进围栏会变成引用块里的两个反引号。</li>
 *   <li><b>多行构造（列表、表格）交给 {@link renderBlocks} 的分支顺序</b>：缩进引用分支排在
 *       {@link isTableStart}、列表分支<strong>之后</strong>，所以 3 空格缩进的表格仍是表格、缩进的
 *       列表项仍是列表项。这里不重复判断它们——重复判断等于把同一件事的真值写在两个地方。</li>
 * </ol>
 */
function isIndentedBlockquote(line) {
  const shape = INDENTED_BLOCKQUOTE.exec(line)
  if (!shape) return false
  const content = shape[1]
  return opensFence(content) === null && !HEADING.test(content) && !BLOCKQUOTE.test(content)
}

/**
 * 一行是否开启新块。这些判定都是无副作用的 {@code test}，因此 OR 的先后不影响结果；但缩进引用必须
 * 列在这里：{@link readParagraph} 靠它把段落切断，否则"正文 + 缩进的从属行"会被拼成一个段落，
 * 缩进永远升不成引用块。（列在最后只是为了与 {@link renderBlocks} 的分支顺序一致：兜底规则殿后。）
 */
function startsNewBlock(lines, index) {
  const line = lines[index]
  return opensFence(line) !== null
    || HEADING.test(line)
    || BLOCKQUOTE.test(line)
    || isTableStart(lines, index)
    || THEMATIC_BREAK.test(line)
    || UNORDERED_ITEM.test(line)
    || ORDERED_ITEM.test(line)
    || isIndentedBlockquote(line)
}

/** 链接目标必须是 https，且能解析出主机名。输入是已转义文本，因此先把 `&amp;` 还原再解析。 */
function isSafeHttpsUrl(value) {
  if (!SAFE_HTTPS_URL.test(value)) return false
  // 转义后才校验，因此"目标里塞了字面量双引号"在这一步表现为 &quot; ——直接拒绝这种形状。
  if (ESCAPED_QUOTE.test(value)) return false
  try {
    const parsed = new URL(value.replaceAll('&amp;', '&'))
    return parsed.protocol === 'https:' && parsed.hostname !== ''
  } catch {
    return false
  }
}

/**
 * `[![alt](图片)](链接)`：图片永远不嵌入，所以外层链接只能拿 alt 文本当标签，图片地址整体丢弃——
 * 绝不把"图片源"升格成一个可点击的锚点。
 */
function renderNestedImageLink(token, depth) {
  const nested = NESTED_IMAGE_LINK_TOKEN.exec(token)
  if (!nested) return renderInline(token, depth + 1)

  const label = renderInline(nested[1], depth + 1)
  const href = nested[3].trim()
  if (!isSafeHttpsUrl(href)) return label
  return `<a href="${href}" rel="noopener noreferrer nofollow">${label}</a>`
}

/**
 * 把一个行内 token 变成标签。唯一会插值进标签的是 href，且已通过 https 校验 + 转义。
 * 任何未通过校验的目标都退化成"只有标签文本"，绝不把目标当文本吐出来。
 */
function renderInlineToken(token, depth) {
  const image = IMAGE_TOKEN.exec(token)
  if (image) return renderInline(image[1], depth + 1)

  const link = LINK_TOKEN.exec(token)
  if (!link) return token

  const label = renderInline(link[1], depth + 1)
  const href = link[2].trim()
  if (!isSafeHttpsUrl(href)) return label
  return `<a href="${href}" rel="noopener noreferrer nofollow">${label}</a>`
}

/**
 * 行内渲染。输入必须已经是转义后的文本：函数只做 token 识别与白名单标签拼接，
 * 未匹配的部分原样透传（它已经是惰性文本）。
 */
function renderInline(text, depth = 0) {
  if (typeof text !== 'string' || text === '') return ''
  if (depth > MAX_INLINE_DEPTH) return text

  let html = ''
  let rest = text
  while (rest !== '') {
    const match = INLINE_TOKEN.exec(rest)
    if (!match) {
      html += rest
      break
    }
    html += rest.slice(0, match.index)
    rest = rest.slice(match.index + match[0].length)
    const [token, nestedImageLink, linkLike, code, bold] = match
    if (nestedImageLink !== undefined) html += renderNestedImageLink(nestedImageLink, depth)
    else if (code !== undefined) html += `<code>${code.slice(1, -1)}</code>`
    else if (bold !== undefined) html += `<strong>${renderInline(bold.slice(2, -2), depth + 1)}</strong>`
    else html += renderInlineToken(linkLike || token, depth)
  }
  return html
}

function readFence(lines, start) {
  const opener = opensFence(lines[start])
  const body = []
  let index = start + 1
  while (index < lines.length && !closesFence(lines[index], opener)) {
    body.push(lines[index])
    index += 1
  }
  return [`<pre><code>${body.join('\n')}</code></pre>`, index < lines.length ? index + 1 : index]
}

function readBlockquote(lines, start) {
  const parts = []
  let index = start
  while (index < lines.length && BLOCKQUOTE.test(lines[index])) {
    parts.push(BLOCKQUOTE.exec(lines[index])[1])
    index += 1
  }
  return [`<blockquote>${renderInline(parts.join(' '))}</blockquote>`, index]
}

/**
 * 连续的缩进行归成一个引用块；缩进在输出里被吃掉（引用块的语义就是"从属内容"）。
 * 终止条件与 {@link isIndentedBlockquote} 一致：中间出现块标记形状的缩进行时，引用块到此为止，
 * 那一行交回 {@link renderBlocks} 按它自己的规则处理（保持"缩进引用不吃块标记"这条不变量）。
 */
function readIndentedBlockquote(lines, start) {
  const parts = []
  let index = start
  while (index < lines.length && isIndentedBlockquote(lines[index])) {
    parts.push(INDENTED_BLOCKQUOTE.exec(lines[index])[1])
    index += 1
  }
  return [`<blockquote>${renderInline(parts.join(' '))}</blockquote>`, index]
}

function readTable(lines, start) {
  const headers = splitTableRow(lines[start])
  const rows = []
  let index = start + 2
  while (index < lines.length && !isBlank(lines[index]) && lines[index].includes('|')) {
    rows.push(splitTableRow(lines[index]))
    index += 1
  }
  const head = headers.map((cell) => `<th>${renderInline(cell)}</th>`).join('')
  const body = rows
    .map((cells) => `<tr>${headers.map((_, column) => `<td>${renderInline(cells[column] ?? '')}</td>`).join('')}</tr>`)
    .join('')
  return [`<table><thead><tr>${head}</tr></thead><tbody>${body}</tbody></table>`, index]
}

function readList(lines, start) {
  const firstOrdered = ORDERED_ITEM.exec(lines[start])
  const ordered = Boolean(firstOrdered)
  const startNum = firstOrdered ? Number.parseInt(firstOrdered[1], 10) : 1
  const items = []
  let index = start
  while (index < lines.length) {
    const line = lines[index]
    const item = (ordered ? ORDERED_ITEM : UNORDERED_ITEM).exec(line)
    if (item) {
      items.push((ordered ? item[2] : item[1]).trim())
      index += 1
      continue
    }
    // 更深缩进的行是当前条目的续行；嵌套层级被压平（子集不支持嵌套列表）。
    const continuation = LIST_CONTINUATION.exec(line)
    if (continuation && items.length > 0) {
      items[items.length - 1] = `${items[items.length - 1]} ${continuation[1]}`
      index += 1
      continue
    }
    break
  }
  const openTag = ordered ? (startNum > 1 ? `<ol start="${startNum}">` : '<ol>') : '<ul>'
  const closeTag = ordered ? '</ol>' : '</ul>'
  return [`${openTag}${items.map((item) => `<li>${renderInline(item)}</li>`).join('')}${closeTag}`, index]
}

function readParagraph(lines, start) {
  const segments = []
  let index = start
  while (index < lines.length && !isBlank(lines[index]) && !startsNewBlock(lines, index)) {
    const rawLine = lines[index]
    const hardBreak = / {2,}$/.test(rawLine)
    segments.push({ text: rawLine.trim(), hardBreak })
    index += 1
  }
  const BR_SENTINEL = '\u0000YDT_BR\u0000'
  let combined = ''
  for (let i = 0; i < segments.length; i += 1) {
    if (i > 0) {
      const prev = segments[i - 1]
      const curr = segments[i]
      combined += (prev.hardBreak || PARAGRAPH_LINE_START_EMOJI.test(curr.text)) ? BR_SENTINEL : ' '
    }
    combined += segments[i].text
  }
  const innerHtml = renderInline(combined).replaceAll(BR_SENTINEL, '<br>')
  return [`<p>${innerHtml}</p>`, index]
}

function renderBlocks(lines) {
  const blocks = []
  let index = 0
  while (index < lines.length) {
    const line = lines[index]
    if (isBlank(line)) {
      index += 1
      continue
    }
    if (opensFence(line)) {
      const [html, next] = readFence(lines, index)
      blocks.push(html)
      index = next
      continue
    }
    const heading = HEADING.exec(line)
    if (heading) {
      const level = heading[1].length
      blocks.push(`<h${level}>${renderInline(heading[2])}</h${level}>`)
      index += 1
      continue
    }
    if (BLOCKQUOTE.test(line)) {
      const [html, next] = readBlockquote(lines, index)
      blocks.push(html)
      index = next
      continue
    }
    if (isTableStart(lines, index)) {
      const [html, next] = readTable(lines, index)
      blocks.push(html)
      index = next
      continue
    }
    if (THEMATIC_BREAK.test(line)) {
      blocks.push('<hr>')
      index += 1
      continue
    }
    if (UNORDERED_ITEM.test(line) || ORDERED_ITEM.test(line)) {
      const [html, next] = readList(lines, index)
      blocks.push(html)
      index = next
      continue
    }
    // 缩进引用是**兜底**规则：必须排在表格与列表之后。这两条规则本来就容忍 0~3 空格缩进
    // （isTableStart 先 trim，UNORDERED_ITEM/ORDERED_ITEM 允许 0~3 空格），排到前面就会把
    // 缩进的表格与列表项静默改写成引用块。
    if (isIndentedBlockquote(line)) {
      const [html, next] = readIndentedBlockquote(lines, index)
      blocks.push(html)
      index = next
      continue
    }
    const [html, next] = readParagraph(lines, index)
    blocks.push(html)
    index = next
  }
  return blocks.join('')
}

/**
 * 把模型产出的 Markdown 渲染成**只含白名单标签**的 HTML。
 *
 * <p>返回值可以直接交给清洗后的 `v-html` 汇点；它就是"清洗后的"值本身。非字符串输入返回空串。</p>
 */
export function renderSafeMarkdown(source) {
  if (typeof source !== 'string' || source === '') return ''
  const escaped = escapeHtml(stripRawHtmlDocument(source))
  if (escaped.trim() === '') return ''
  return renderBlocks(escaped.split(/\r?\n/))
}

/**
 * 取**渲染结果**里的二级章节标题（纯文本），供章节导航使用。
 *
 * <p><b>契约</b>：{@code html} 必须是 {@link renderSafeMarkdown} 的返回值，<strong>不能是模型原文</strong>。
 * 本函数把输入交给浏览器的 HTML 解析器（一个不挂载、也从不进入文档的游离文档），也就是说传进来的
 * 字符串会被当作标记解析；把模型原文喂进来等于绕开整条清洗管线，是这个模块里唯一不允许的误用。
 * 调用方（`AgentDelivery.vue`）传的就是 {@code renderSafeMarkdown(props.delivery)} 的结果。</p>
 *
 * <p><b>为什么必须读渲染结果，而不是拿正则去扫 Markdown 源码</b>：源码里的 {@code ##} 可能落在代码
 * 围栏内（示例文本），正则会把示例数成章节、凭空多出一个导航项；围栏在渲染结果里是
 * {@code <pre><code>} 里的惰性文本，永远不会变成 {@code <h2>}。行内标记（粗体、行内代码、链接）也由
 * 解析器还原成纯文本，不必在这里重写一遍 HTML 语义——这也正是本函数放在渲染器模块里、
 * 而不是让调用方自己 {@code querySelector} 的原因。</p>
 *
 * <p>只认 {@code h2}（交付物的章节级），不认 {@code h1} 与 {@code h3}~{@code h6}；非字符串或空串返回空数组。</p>
 *
 * <p>注意：本函数（不像 {@link renderSafeMarkdown}）需要 DOM 环境（浏览器 / jsdom）。</p>
 */
export function sectionsOfRenderedHtml(html) {
  if (typeof html !== 'string' || html === '') return []
  const parsed = new DOMParser().parseFromString(html, 'text/html')
  return Array.from(parsed.querySelectorAll('h2'), (heading) => heading.textContent.trim())
}
