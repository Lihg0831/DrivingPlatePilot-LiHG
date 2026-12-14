/**
 * 报告正文可读性预处理（纯展示层，严格在 {@link renderSafeMarkdown} 之前运行）。
 *
 * <p>解决两类真实阅读痛点：</p>
 * <ol>
 *   <li><b>一大坨分号段落</b>：历史报告或模型偶发把多名学员/多条优先级用中文分号（{@code ；}）挤在
 *       一段里；在尊重括号配对与代码围栏的前提下自动拆为 Markdown 列表，并用粗体标出每条前导主语
 *       （如 {@code **刘宇航**}、{@code **第一优先级**}、{@code **针对刘宇航**}）。</li>
 *   <li><b>数据库原始高精度尾零</b>：诸如 {@code 0.000000%}、{@code 40.000000%}、{@code 33.333333%}、
 *       {@code 85.6000} 这类 4 位及以上小数在阅读时干扰极大，仅在展示层整理为 {@code 0%}、{@code 40%}、
 *       {@code 33.3%}、{@code 85.6}，不触碰 1~3 位常规小数、版本号与日期。</li>
 * </ol>
 *
 * <p><b>安全不变量</b>：本模块只产出纯 Markdown 文本，最终 DOM 渲染仍完全经过
 * {@code renderSafeMarkdown} 的原始 HTML 剥离、全量转义与白名单标签管线。</p>
 */

const FENCE_MARKER = /^(`{3,}|~{3,})(.*)$/
const FENCE_CLOSER = /^(`{3,}|~{3,})\s*$/
const STRUCTURAL_LINE = /^\s*(?:#{1,6}\s|>|\||[-*+]\s|\d{1,9}[.)]\s)/
const INDENTED_LINE = /^(?:\t| {2,})\S/
const LIST_LINE = /^(\s*(?:[-*+]|\d{1,9}[.)])\s+)(.+)$/
const LEAD_LABEL = /^([^：:，,。！？*`\n]{1,22})：(.+)$/
const LONG_DECIMAL = /(?<![\d.\w])(\d+\.\d{4,})(%?)(?!\.\d)/g
const INLINE_CODE_OR_URL = /(`[^`]*`|https?:\/\/[^\s)]+)/g

const OPEN_BRACKETS = new Set(['（', '(', '【', '[', '「', '『', '《'])
const CLOSE_BRACKETS = new Set(['）', ')', '】', ']', '」', '』', '》'])

function opensFence(line) {
  const match = FENCE_MARKER.exec(line)
  if (!match) return null
  const marker = match[1]
  if (marker[0] === '`' && match[2].includes('`')) return null
  return { character: marker[0], length: marker.length }
}

function closesFence(line, opener) {
  const match = FENCE_CLOSER.exec(line)
  return match !== null && match[1][0] === opener.character && match[1].length >= opener.length
}

function formatLongDecimal(rawNumber) {
  const stripped = rawNumber.replace(/0+$/, '').replace(/\.$/, '')
  const dotIndex = stripped.indexOf('.')
  if (dotIndex < 0 || stripped.length - dotIndex - 1 <= 2) {
    return stripped
  }
  const parsed = Number(rawNumber)
  if (!Number.isFinite(parsed)) return rawNumber
  return parsed.toFixed(1).replace(/\.0$/, '')
}

/**
 * 清理 4 位及以上数据库浮点小数噪声（保留行内代码、URL、版本号与 1~3 位正常小数）。
 */
export function prettifyDisplayNumbers(text) {
  if (typeof text !== 'string' || text === '') return ''
  return text
    .split(INLINE_CODE_OR_URL)
    .map((segment) => {
      if (!segment) return ''
      if ((segment.startsWith('`') && segment.endsWith('`')) || /^https?:\/\//i.test(segment)) {
        return segment
      }
      return segment.replace(LONG_DECIMAL, (_, num, pct) => `${formatLongDecimal(num)}${pct}`)
    })
    .join('')
}

/**
 * 按顶层中文分号拆分（括号内与反引号内的分号不拆）。
 */
function splitTopLevelSemicolons(line) {
  const segments = []
  let depth = 0
  let inCode = false
  let start = 0

  for (let i = 0; i < line.length; i += 1) {
    const ch = line[i]
    if (ch === '`') {
      inCode = !inCode
      continue
    }
    if (inCode) continue
    if (OPEN_BRACKETS.has(ch)) {
      depth += 1
    } else if (CLOSE_BRACKETS.has(ch) && depth > 0) {
      depth -= 1
    } else if (ch === '；' && depth === 0) {
      const part = line.slice(start, i).trim()
      if (part) segments.push(part)
      start = i + 1
    }
  }
  const tail = line.slice(start).trim()
  if (tail) segments.push(tail)
  return segments
}

function formatLeadLabel(text) {
  if (!text || text.includes('**')) return text
  const match = LEAD_LABEL.exec(text)
  if (!match) return text
  const label = match[1].trim()
  const rest = match[2].trim()
  if (!label || !rest || /^https?$/i.test(label)) return text
  return `**${label}**：${rest}`
}

function hasCleanLeadLabel(text) {
  if (!text || text.includes('**')) return false
  const match = LEAD_LABEL.exec(text)
  if (!match) return false
  const label = match[1].trim()
  return Boolean(label && match[2].trim() && !/^https?$/i.test(label))
}

function formatPlainLine(line) {
  const cleaned = prettifyDisplayNumbers(line)

  // 已是列表项：仅柔和加粗中文前导主语
  const listMatch = LIST_LINE.exec(cleaned)
  if (listMatch) {
    return `${listMatch[1]}${formatLeadLabel(listMatch[2])}`
  }

  // 标题、引用、表格、缩进行不拆段
  if (STRUCTURAL_LINE.test(cleaned) || INDENTED_LINE.test(cleaned)) {
    return cleaned
  }

  const trimmed = cleaned.trim()
  if (!trimmed.includes('；')) {
    return cleaned
  }

  const segments = splitTopLevelSemicolons(trimmed)
  if (segments.length < 2) {
    return cleaned
  }

  const labeledCount = segments.filter((seg) => hasCleanLeadLabel(seg)).length
  const isDenseMultiClause = trimmed.length >= 60 && segments.every((seg) => seg.length >= 8)

  if (labeledCount >= 2 || isDenseMultiClause) {
    return segments.map((seg) => `- ${formatLeadLabel(seg)}`).join('\n')
  }
  return cleaned
}

/**
 * 提升交付物 Markdown 可读性（保持围栏代码块逐字不变）。
 */
export function formatDeliveryForReadability(source) {
  if (typeof source !== 'string' || source === '') return ''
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
      if (line.trim() === '') return line
      return formatPlainLine(line)
    })
    .join('\n')
}
