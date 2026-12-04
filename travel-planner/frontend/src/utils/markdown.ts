/**
 * 极简 Markdown 渲染：只覆盖 agent 实际会输出的几种结构。
 *
 * 为什么不直接用 marked：项目是离线构建，多一个依赖就多一份供应链和体积；
 * agent 输出用到的语法就那么几样（粗体、标题、列表、引用、代码、表格、链接）。
 *
 * 安全约定：**先转义再解析**。所有来自模型/用户的字符在拼接前都过 `escapeHtml`，
 * 插入的标签全部由这里生成，所以 `v-html` 出去的字符串里不可能夹带原始 HTML。
 */

const ESCAPES: Record<string, string> = {
  '&': '&amp;',
  '<': '&lt;',
  '>': '&gt;',
  '"': '&quot;',
  "'": '&#39;'
}

function escapeHtml(value: string): string {
  return value.replace(/[&<>"']/g, (char) => ESCAPES[char] ?? char)
}

/** 行内语法：代码、粗体、斜体、链接。入参是原始文本，出参是安全 HTML。 */
function inline(raw: string): string {
  let text = escapeHtml(raw)
  text = text.replace(/`([^`]+)`/g, '<code>$1</code>')
  text = text.replace(/\*\*([^*\n]+)\*\*/g, '<strong>$1</strong>')
  text = text.replace(/__([^_\n]+)__/g, '<strong>$1</strong>')
  text = text.replace(/(^|[^*])\*([^*\n]+)\*(?!\*)/g, '$1<em>$2</em>')
  text = text.replace(
    /\[([^\]]+)\]\((https?:\/\/[^\s)]+)\)/g,
    '<a href="$2" target="_blank" rel="noopener noreferrer">$1</a>'
  )
  return text
}

const CODE_PLACEHOLDER = /^@@CODE(\d+)@@$/

/** 先把围栏代码块抽走，避免块内的 `-`、`#`、`**` 被当成结构。 */
function extractCodeFences(source: string): { text: string; blocks: string[] } {
  const blocks: string[] = []
  const text = source.replace(/```[^\n]*\n?([\s\S]*?)```/g, (_match, code: string) => {
    blocks.push(`<pre><code>${escapeHtml(code.replace(/\n$/, ''))}</code></pre>`)
    return `\n@@CODE${blocks.length - 1}@@\n`
  })
  return { text, blocks }
}

function isTableRow(line: string): boolean {
  return /^\s*\|.*\|\s*$/.test(line)
}

function isTableDivider(line: string): boolean {
  return /^\s*\|[\s:|-]+\|\s*$/.test(line) && line.includes('-')
}

function splitRow(line: string): string[] {
  return line
    .trim()
    .replace(/^\||\|$/g, '')
    .split('|')
    .map((cell) => cell.trim())
}

/**
 * 把 Markdown 文本渲染成可直接放进 `v-html` 的 HTML 片段。
 *
 * @param source 原始文本
 * @returns 安全 HTML；空输入返回空串
 */
export function renderMarkdown(source: string): string {
  if (!source || !source.trim()) {
    return ''
  }
  const normalized = source.replace(/\r\n?/g, '\n')
  const { text, blocks } = extractCodeFences(normalized)
  const lines = text.split('\n')
  const out: string[] = []

  let paragraph: string[] = []
  let quote: string[] = []
  let list: { type: 'ul' | 'ol'; items: string[] } | null = null
  let table: { header: string[]; rows: string[][] } | null = null

  const flushParagraph = () => {
    if (paragraph.length > 0) {
      out.push(`<p>${paragraph.map(inline).join('<br>')}</p>`)
      paragraph = []
    }
  }
  const flushList = () => {
    if (list) {
      const items = list.items.map((item) => `<li>${inline(item)}</li>`).join('')
      out.push(`<${list.type}>${items}</${list.type}>`)
      list = null
    }
  }
  const flushQuote = () => {
    if (quote.length > 0) {
      out.push(`<blockquote>${quote.map(inline).join('<br>')}</blockquote>`)
      quote = []
    }
  }
  const flushTable = () => {
    if (table) {
      const head = table.header.map((cell) => `<th>${inline(cell)}</th>`).join('')
      const body = table.rows
        .map((row) => `<tr>${row.map((cell) => `<td>${inline(cell)}</td>`).join('')}</tr>`)
        .join('')
      out.push(
        `<div class="md-table"><table><thead><tr>${head}</tr></thead><tbody>${body}</tbody></table></div>`
      )
      table = null
    }
  }
  const flushAll = () => {
    flushParagraph()
    flushList()
    flushQuote()
    flushTable()
  }

  for (let index = 0; index < lines.length; index += 1) {
    const rawLine = lines[index]
    const line = rawLine.trimEnd()

    if (line.trim() === '') {
      flushAll()
      continue
    }

    const codeMatch = line.trim().match(CODE_PLACEHOLDER)
    if (codeMatch) {
      flushAll()
      out.push(blocks[Number(codeMatch[1])] ?? '')
      continue
    }

    // 表格：连续的 |...| 行，第二行是分隔行才算表格
    if (isTableRow(line)) {
      if (table) {
        if (!isTableDivider(line)) {
          table.rows.push(splitRow(line))
        }
        continue
      }
      const next = lines[index + 1]
      if (next && isTableRow(next) && isTableDivider(next)) {
        flushAll()
        table = { header: splitRow(line), rows: [] }
      } else {
        flushAll()
        paragraph.push(line)
      }
      continue
    }
    if (table) {
      flushTable()
    }

    const heading = line.match(/^(#{1,6})\s+(.*)$/)
    if (heading) {
      flushAll()
      const level = Math.min(heading[1].length + 2, 6)
      out.push(`<h${level}>${inline(heading[2])}</h${level}>`)
      continue
    }

    const bullet = line.match(/^\s*[-*•]\s+(.*)$/)
    if (bullet) {
      flushParagraph()
      flushQuote()
      flushTable()
      if (!list || list.type !== 'ul') {
        flushList()
        list = { type: 'ul', items: [] }
      }
      list.items.push(bullet[1])
      continue
    }

    const ordered = line.match(/^\s*\d+[.)]\s+(.*)$/)
    if (ordered) {
      flushParagraph()
      flushQuote()
      flushTable()
      if (!list || list.type !== 'ol') {
        flushList()
        list = { type: 'ol', items: [] }
      }
      list.items.push(ordered[1])
      continue
    }

    const quoted = line.match(/^>\s?(.*)$/)
    if (quoted) {
      flushParagraph()
      flushList()
      flushTable()
      quote.push(quoted[1])
      continue
    }

    // 分隔线
    if (/^\s*([-*_])\1{2,}\s*$/.test(line)) {
      flushAll()
      out.push('<hr>')
      continue
    }

    flushList()
    flushQuote()
    flushTable()
    paragraph.push(line)
  }

  flushAll()
  return out.join('\n')
}
