<script setup lang="ts">
import { nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useDebounceFn } from '@vueuse/core'
import AppButton from '@/components/ui/AppButton.vue'
import {
  captureSelection,
  findBlockRoot,
  resolveAnchor,
} from '@/utils/textSelection'
import type {
  Annotation,
  AnnotationSelection,
  CreateAnnotationPayload,
  HighlightType,
} from '@/types/annotation'

const props = defineProps<{
  annotations: Annotation[]
  activeId: number | null
  canAnnotate: boolean
  isMobile: boolean
  hideResolved: boolean
}>()

const emit = defineEmits<{
  create: [payload: CreateAnnotationPayload]
  select: [id: number]
}>()

/** 每个批注按 Range 矩形拆成多个盒子，支持跨行高亮 */
interface HighlightBox {
  key: string
  annotationId: number
  userId: number
  highlightType: HighlightType
  resolved: boolean
  left: number
  top: number
  width: number
  height: number
}

/** 批注作者边框色：按 userId 稳定哈希到 8 色调色板 */
const USER_COLORS = [
  '#6366f1',
  '#ec4899',
  '#f59e0b',
  '#10b981',
  '#0ea5e9',
  '#8b5cf6',
  '#ef4444',
  '#14b8a6',
]

const HIGHLIGHT_BACKGROUNDS: Record<HighlightType, string> = {
  discussion: 'rgba(250, 204, 21, 0.28)',
  info: 'rgba(59, 130, 246, 0.22)',
}

const RESOLVED_BACKGROUND = 'rgba(148, 163, 184, 0.22)'
const RESOLVED_BORDER = '#cbd5e1'

const overlayRef = ref<HTMLElement | null>(null)
const composerRef = ref<HTMLElement | null>(null)
const boxes = ref<HighlightBox[]>([])

// —— 选择浮层 ——
const popupVisible = ref(false)
const popupTop = ref(0)
const popupLeft = ref(0)
const popupBlockId = ref<string | null>(null)
const popupSelection = ref<AnnotationSelection | null>(null)
const draftType = ref<HighlightType>('discussion')
const draftComment = ref('')

const POPUP_WIDTH = 320
const POPUP_ESTIMATED_HEIGHT = 240
const VIEWPORT_MARGIN = 8

/** 覆盖层与纸张重合，用它的 rect 作为相对坐标原点 */
function paperElement(): HTMLElement | null {
  return overlayRef.value?.parentElement ?? null
}

function colorForUser(userId: number): string {
  return USER_COLORS[Math.abs(userId) % USER_COLORS.length]
}

/** 重新计算所有批注高亮矩形；报告内容/批注变化、窗口尺寸变化时调用 */
function recompute(): void {
  const overlay = overlayRef.value
  const paper = paperElement()
  if (!overlay || !paper) {
    boxes.value = []
    return
  }

  const blockMap = new Map<string, HTMLElement>()
  paper.querySelectorAll<HTMLElement>('[data-block-id]').forEach((element) => {
    const blockId = element.dataset.blockId
    if (blockId) blockMap.set(blockId, element)
  })

  const origin = overlay.getBoundingClientRect()
  const next: HighlightBox[] = []

  for (const annotation of props.annotations) {
    if (props.hideResolved && annotation.status !== 'open') continue
    // 脏数据可能缺少选区，直接跳过，避免 resolveAnchor 抛错
    if (!annotation.selection) continue
    const block = blockMap.get(annotation.blockId)
    if (!block) continue
    const range = resolveAnchor(block, annotation.selection)
    if (!range) continue

    const resolved = annotation.status !== 'open'
    Array.from(range.getClientRects()).forEach((rect, index) => {
      // 换行产生的小数矩形/零宽矩形不渲染
      if (rect.width <= 1 || rect.height <= 1) return
      next.push({
        key: `${annotation.id}-${index}`,
        annotationId: annotation.id,
        userId: annotation.userId,
        highlightType: annotation.highlightType,
        resolved,
        left: rect.left - origin.left,
        top: rect.top - origin.top,
        width: rect.width,
        height: rect.height,
      })
    })
  }

  boxes.value = next
}

const scheduleRecompute = useDebounceFn(recompute, 60)

/** 高亮盒子样式：讨论黄 / 提示蓝，已关闭灰显，激活时加深边框 */
function boxStyle(box: HighlightBox): Record<string, string> {
  const base = {
    left: `${box.left}px`,
    top: `${box.top}px`,
    width: `${box.width}px`,
    height: `${box.height}px`,
    backgroundColor: box.resolved ? RESOLVED_BACKGROUND : HIGHLIGHT_BACKGROUNDS[box.highlightType],
    borderColor: box.resolved ? RESOLVED_BORDER : colorForUser(box.userId),
    opacity: box.resolved ? '0.55' : '1',
  }
  if (box.annotationId === props.activeId) {
    return { ...base, boxShadow: '0 0 0 2px rgba(99, 102, 241, 0.55)' }
  }
  return base
}

function closeComposer(): void {
  popupVisible.value = false
  popupBlockId.value = null
  popupSelection.value = null
  draftType.value = 'discussion'
  draftComment.value = ''
}

/** 根据选区矩形计算浮层位置：默认下方，空间不足翻到上方，水平 clamp 到视口 */
function placeComposer(rect: DOMRect, blockId: string, selection: AnnotationSelection): void {
  let left = rect.left + rect.width / 2 - POPUP_WIDTH / 2
  left = Math.min(
    Math.max(VIEWPORT_MARGIN, left),
    Math.max(VIEWPORT_MARGIN, window.innerWidth - POPUP_WIDTH - VIEWPORT_MARGIN),
  )

  let top = rect.bottom + VIEWPORT_MARGIN
  if (top + POPUP_ESTIMATED_HEIGHT > window.innerHeight - VIEWPORT_MARGIN) {
    top = Math.max(VIEWPORT_MARGIN, rect.top - POPUP_ESTIMATED_HEIGHT - VIEWPORT_MARGIN)
  }

  popupLeft.value = left
  popupTop.value = top
  popupBlockId.value = blockId
  popupSelection.value = selection
  draftType.value = 'discussion'
  draftComment.value = ''
  popupVisible.value = true
}

/** 鼠标松开后读取窗口选区；必须非空且位于同一个 block 内 */
function handlePaperMouseUp(event: MouseEvent): void {
  if (!props.canAnnotate || props.isMobile) return
  const target = event.target
  // 点击已有高亮表示选中批注，不创建新批注
  if (target instanceof HTMLElement && target.closest('[data-annotation-highlight]')) return

  const paper = paperElement()
  if (!paper) return

  // 等浏览器完成选区更新后再读取
  window.setTimeout(() => {
    if (!popupVisible.value) {
      const selection = window.getSelection()
      if (!selection || selection.isCollapsed || selection.rangeCount === 0) return
      const anchorElement =
        selection.anchorNode instanceof Element
          ? selection.anchorNode
          : selection.anchorNode?.parentElement ?? null
      const focusElement =
        selection.focusNode instanceof Element
          ? selection.focusNode
          : selection.focusNode?.parentElement ?? null
      if (!anchorElement || !focusElement) return
      if (!paper.contains(anchorElement) || !paper.contains(focusElement)) return
      // 输入框/文本域中的选择不创建批注
      if (anchorElement.closest('input, textarea') || focusElement.closest('input, textarea')) {
        return
      }

      const captured = captureSelection(paper)
      if (!captured) return
      const block = findBlockRoot(selection.anchorNode)
      const blockId = block?.dataset.blockId
      if (!blockId) return

      const rect = selection.getRangeAt(0).getBoundingClientRect()
      if (rect.width === 0 && rect.height === 0) return
      placeComposer(rect, blockId, captured)
    }
  }, 0)
}

function submitComposer(): void {
  const blockId = popupBlockId.value
  const selection = popupSelection.value
  if (!blockId || !selection) return

  const payload: CreateAnnotationPayload = {
    blockId,
    selection,
    highlightType: draftType.value,
  }
  const content = draftComment.value.trim()
  if (content) payload.initialComment = content

  emit('create', payload)
  closeComposer()
  window.getSelection()?.removeAllRanges()
}

function handleDocumentMouseDown(event: MouseEvent): void {
  const target = event.target
  if (target instanceof Node && composerRef.value?.contains(target)) return
  closeComposer()
}

function handleWindowKeydown(event: KeyboardEvent): void {
  if (event.key === 'Escape' && popupVisible.value) closeComposer()
}

// —— 生命周期：监听内容变化、窗口尺寸与选区鼠标事件 ——
let mutationObserver: MutationObserver | null = null

onMounted(() => {
  void nextTick(recompute)

  const paper = paperElement()
  if (paper) {
    paper.addEventListener('mouseup', handlePaperMouseUp)
    mutationObserver = new MutationObserver((mutations) => {
      // 覆盖层自身盒子的增删不算内容变化，避免重复计算形成循环
      const overlay = overlayRef.value
      const relevant = mutations.some((mutation) => {
        const target = mutation.target
        return !(overlay && target instanceof Node && overlay.contains(target))
      })
      if (relevant) scheduleRecompute()
    })
    mutationObserver.observe(paper, {
      childList: true,
      subtree: true,
      characterData: true,
    })
  }

  window.addEventListener('resize', scheduleRecompute)
  document.addEventListener('mousedown', handleDocumentMouseDown)
  window.addEventListener('keydown', handleWindowKeydown)

  // 字体加载完成后行高可能变化，需要重新计算矩形
  document.fonts?.ready.then(() => scheduleRecompute()).catch(() => {})
})

onBeforeUnmount(() => {
  const paper = paperElement()
  paper?.removeEventListener('mouseup', handlePaperMouseUp)
  mutationObserver?.disconnect()
  mutationObserver = null
  window.removeEventListener('resize', scheduleRecompute)
  document.removeEventListener('mousedown', handleDocumentMouseDown)
  window.removeEventListener('keydown', handleWindowKeydown)
})

watch(() => props.annotations, scheduleRecompute, { deep: true })
watch(() => props.hideResolved, () => void nextTick(recompute))
</script>

<template>
  <div ref="overlayRef" class="pointer-events-none absolute inset-0 z-20">
    <button
      v-for="box in boxes"
      :key="box.key"
      type="button"
      data-annotation-highlight
      class="pointer-events-auto absolute cursor-pointer rounded-sm border-b-2 transition-shadow"
      :style="boxStyle(box)"
      :title="`查看批注 #${box.annotationId}`"
      @click.stop="emit('select', box.annotationId)"
    />

    <!-- 创建批注浮层：挂在 body 上，避免被画布滚动容器裁切 -->
    <Teleport to="body">
      <div
        v-if="popupVisible"
        ref="composerRef"
        class="annotation-composer fixed z-[1000] w-80 rounded-xl border border-[color:var(--color-border)] bg-[color:var(--color-surface-elevated)] p-3 shadow-overlay"
        :style="{ top: `${popupTop}px`, left: `${popupLeft}px` }"
        role="dialog"
        aria-label="添加批注"
        @mousedown.stop
      >
        <div class="flex items-center justify-between">
          <span class="text-sm font-semibold text-neutral-800 dark:text-neutral-100">添加批注</span>
          <span class="text-[11px] text-neutral-400">高亮类型</span>
        </div>

        <div class="mt-2 flex items-center gap-2">
          <button
            type="button"
            :class="[
              'inline-flex items-center gap-1 rounded-md border px-2 py-1 text-xs transition-colors',
              draftType === 'discussion'
                ? 'border-amber-400 bg-amber-50 text-amber-700 dark:border-amber-500/50 dark:bg-amber-500/10 dark:text-amber-300'
                : 'border-[color:var(--color-border)] text-neutral-500 hover:bg-neutral-100 dark:hover:bg-neutral-800',
            ]"
            @click="draftType = 'discussion'"
          >
            <span class="h-2 w-2 rounded-full bg-amber-400" />
            讨论
          </button>
          <button
            type="button"
            :class="[
              'inline-flex items-center gap-1 rounded-md border px-2 py-1 text-xs transition-colors',
              draftType === 'info'
                ? 'border-blue-400 bg-blue-50 text-blue-700 dark:border-blue-500/50 dark:bg-blue-500/10 dark:text-blue-300'
                : 'border-[color:var(--color-border)] text-neutral-500 hover:bg-neutral-100 dark:hover:bg-neutral-800',
            ]"
            @click="draftType = 'info'"
          >
            <span class="h-2 w-2 rounded-full bg-blue-400" />
            提示
          </button>
        </div>

        <textarea
          v-model="draftComment"
          rows="2"
          maxlength="5000"
          placeholder="补充说明（可选），支持 Markdown"
          class="mt-2 w-full resize-none rounded-lg border border-[color:var(--color-border)] bg-[color:var(--color-surface)] px-2.5 py-2 text-xs leading-relaxed text-neutral-900 placeholder:text-neutral-400 focus:border-brand-500 focus:outline-none focus:ring-2 focus:ring-brand-500/15 dark:text-neutral-100"
        />

        <div class="mt-2 flex justify-end gap-2">
          <AppButton size="sm" variant="secondary" @click="closeComposer">取消</AppButton>
          <AppButton size="sm" @click="submitComposer">添加批注</AppButton>
        </div>
      </div>
    </Teleport>
  </div>
</template>
