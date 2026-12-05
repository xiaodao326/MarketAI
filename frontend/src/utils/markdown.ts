import DOMPurify from 'dompurify'
import { marked } from 'marked'

/** 正则元字符转义，昵称来自用户输入，直接拼进正则前必须处理 */
function escapeRegExp(value: string): string {
  return value.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
}

/**
 * 在已净化的 DOM 文本节点上高亮 @昵称。
 * 只遍历文本节点，绝不把正则应到整段 HTML 字符串上，避免命中标签属性。
 */
function highlightMentions(html: string, names: string[]): string {
  const unique = [...new Set(names.filter((name) => name.trim().length > 0))]
  if (unique.length === 0) return html

  // 长昵称优先，避免 @Ann 抢先命中 @Anna
  const sorted = [...unique].sort((a, b) => b.length - a.length)
  const pattern = new RegExp(
    `@(?:${sorted.map(escapeRegExp).join('|')})(?![\\p{L}\\p{N}_@.-])`,
    'gu',
  )

  const template = document.createElement('template')
  template.innerHTML = html

  const walker = document.createTreeWalker(template.content, NodeFilter.SHOW_TEXT)
  const textNodes: Text[] = []
  while (walker.nextNode()) {
    textNodes.push(walker.currentNode as Text)
  }

  for (const node of textNodes) {
    const text = node.nodeValue ?? ''
    pattern.lastIndex = 0
    if (!pattern.test(text)) continue

    pattern.lastIndex = 0
    const fragment = document.createDocumentFragment()
    let lastIndex = 0
    let match: RegExpExecArray | null
    while ((match = pattern.exec(text)) !== null) {
      if (match.index > lastIndex) {
        fragment.appendChild(document.createTextNode(text.slice(lastIndex, match.index)))
      }
      const span = document.createElement('span')
      span.className = 'text-blue-600'
      span.textContent = match[0]
      fragment.appendChild(span)
      lastIndex = match.index + match[0].length
    }
    if (lastIndex < text.length) {
      fragment.appendChild(document.createTextNode(text.slice(lastIndex)))
    }
    node.replaceWith(fragment)
  }

  return template.innerHTML
}

/**
 * Markdown → 净化 → 文本节点高亮；任何一步都不直接信任原始内容。
 * 供看板评论与报告批注评论共用。
 */
export function renderMarkdown(content: string, mentionNames: string[] = []): string {
  const raw = marked.parse(content ?? '', { gfm: true, breaks: true }) as string
  const safe = DOMPurify.sanitize(raw)
  return highlightMentions(safe, mentionNames)
}
