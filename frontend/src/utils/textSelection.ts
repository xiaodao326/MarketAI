import type { AnnotationSelection } from '@/types/annotation'

/** 选区前后上下文的最大字符数 */
const CONTEXT_LENGTH = 32

/** 向上查找最近的 block 根节点（画布为每个 block 标注了 data-block-id） */
export function findBlockRoot(node: Node | null): HTMLElement | null {
  let current: Node | null = node
  while (current) {
    if (current instanceof HTMLElement && current.hasAttribute('data-block-id')) {
      return current
    }
    current = current.parentNode
  }
  return null
}

/** block 根节点的纯文本（与后端保存偏移时使用的 textContent 一致） */
export function getBlockText(root: HTMLElement): string {
  return root.textContent ?? ''
}

/**
 * 把 Range 边界（容器节点 + 偏移）换算成 block 根节点文本内的相对偏移。
 * 文本节点通过 TreeWalker 累计前面的文本长度；元素边界回退到 Range 文本长度统计。
 */
function textOffsetWithin(root: HTMLElement, container: Node, offset: number): number | null {
  if (!root.contains(container)) return null

  if (container.nodeType === Node.TEXT_NODE) {
    const walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT)
    let total = 0
    let current = walker.nextNode() as Text | null
    while (current) {
      if (current === container) {
        return total + Math.min(offset, current.nodeValue?.length ?? 0)
      }
      total += current.nodeValue?.length ?? 0
      current = walker.nextNode() as Text | null
    }
    return null
  }

  // Range 边界落在元素节点时，用 Range 统计该边界之前的文本长度
  const range = document.createRange()
  range.selectNodeContents(root)
  range.setEnd(container, offset)
  return range.toString().length
}

/**
 * 读取当前窗口选区并转换为某个 block 内的相对偏移。
 * 选区必须非空且起止点位于同一个 block，否则返回 null。
 *
 * @param root 选区所在的容器（通常是画布纸张），必须是 block 根的祖先
 */
export function captureSelection(root: HTMLElement): AnnotationSelection | null {
  const selection = window.getSelection()
  if (!selection || selection.rangeCount === 0 || selection.isCollapsed) return null

  const range = selection.getRangeAt(0)
  const anchorBlock = findBlockRoot(range.startContainer)
  const focusBlock = findBlockRoot(range.endContainer)
  if (!anchorBlock || !focusBlock || anchorBlock !== focusBlock) return null
  if (!root.contains(anchorBlock)) return null

  const startOffset = textOffsetWithin(anchorBlock, range.startContainer, range.startOffset)
  const endOffset = textOffsetWithin(anchorBlock, range.endContainer, range.endOffset)
  if (startOffset === null || endOffset === null || endOffset <= startOffset) return null

  const text = range.toString()
  if (!text.trim()) return null

  const blockText = getBlockText(anchorBlock)
  return {
    startOffset,
    endOffset,
    text,
    prefix: blockText.slice(Math.max(0, startOffset - CONTEXT_LENGTH), startOffset),
    suffix: blockText.slice(endOffset, endOffset + CONTEXT_LENGTH),
  }
}

/** 按相对偏移在 block 文本节点中还原 Range；偏移越界或 block 无文本时返回 null */
export function rangeFromOffsets(root: HTMLElement, start: number, end: number): Range | null {
  const textLength = getBlockText(root).length
  if (start < 0 || end <= start || start > textLength) return null
  const safeEnd = Math.min(end, textLength)

  const walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT)
  let total = 0
  let startNode: Text | null = null
  let startOffset = 0
  let endNode: Text | null = null
  let endOffset = 0

  let current = walker.nextNode() as Text | null
  while (current) {
    const length = current.nodeValue?.length ?? 0
    if (startNode === null && start >= total && start <= total + length) {
      startNode = current
      startOffset = start - total
    }
    if (endNode === null && safeEnd >= total && safeEnd <= total + length) {
      endNode = current
      endOffset = safeEnd - total
    }
    if (startNode && endNode) break
    total += length
    current = walker.nextNode() as Text | null
  }

  if (!startNode || !endNode) return null
  const range = document.createRange()
  range.setStart(startNode, startOffset)
  range.setEnd(endNode, endOffset)
  return range
}

/** 两个字符串末尾的最大公共长度（用于比较选区前缀上下文） */
function commonSuffixLength(left: string, right: string): number {
  let count = 0
  while (
    count < left.length &&
    count < right.length &&
    left[left.length - 1 - count] === right[right.length - 1 - count]
  ) {
    count += 1
  }
  return count
}

/** 两个字符串开头的最大公共长度（用于比较选区后缀上下文） */
function commonPrefixLength(left: string, right: string): number {
  let count = 0
  while (count < left.length && count < right.length && left[count] === right[count]) {
    count += 1
  }
  return count
}

/**
 * 把已保存的选区解析为当前 DOM 中的 Range。
 * 偏移仍命中相同文本时直接使用；否则在 block 文本中搜索相同文本，
 * 按前后上下文匹配数与离原偏移的距离评分，选择最可能的候选；无候选返回 null（orphaned）。
 */
export function resolveAnchor(
  root: HTMLElement,
  selection: AnnotationSelection,
): Range | null {
  const text = getBlockText(root)
  const { startOffset, endOffset } = selection
  if (
    startOffset >= 0 &&
    endOffset > startOffset &&
    endOffset <= text.length &&
    text.slice(startOffset, endOffset) === selection.text
  ) {
    return rangeFromOffsets(root, startOffset, endOffset)
  }

  const needle = selection.text
  if (!needle) return null

  let bestIndex = -1
  let bestScore = Number.NEGATIVE_INFINITY
  let from = 0
  while (from <= text.length) {
    const index = text.indexOf(needle, from)
    if (index === -1) break

    const before = text.slice(Math.max(0, index - CONTEXT_LENGTH), index)
    const after = text.slice(index + needle.length, index + needle.length + CONTEXT_LENGTH)
    const contextScore =
      commonSuffixLength(before, selection.prefix ?? '') +
      commonPrefixLength(after, selection.suffix ?? '')
    // 上下文匹配优先，其次选择离原始偏移最近的候选
    const score = contextScore * 1_000_000 - Math.abs(index - startOffset)
    if (score > bestScore) {
      bestScore = score
      bestIndex = index
    }
    from = index + Math.max(1, needle.length)
  }

  if (bestIndex === -1) return null
  return rangeFromOffsets(root, bestIndex, bestIndex + needle.length)
}
