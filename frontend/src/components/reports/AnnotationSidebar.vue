<script setup lang="ts">
import { computed } from 'vue'
import { ChatBubbleLeftIcon, ChatBubbleLeftRightIcon, XMarkIcon } from '@heroicons/vue/24/outline'
import { formatRelativeTime } from '@/utils/relativeTime'
import type { Annotation, AnnotationFilter, AnnotationStatus } from '@/types/annotation'

const props = defineProps<{
  annotations: Annotation[]
  activeId: number | null
  filter: AnnotationFilter
  hideResolved: boolean
  /** 当前是否为移动端只读视图 */
  isMobile?: boolean
  /** 全部批注数（不受侧栏过滤影响），缺省回退到当前列表长度 */
  total?: number
}>()

const emit = defineEmits<{
  select: [id: number]
  'update:filter': [filter: AnnotationFilter]
  'update:hide-resolved': [value: boolean]
  close: []
}>()

const FILTERS: Array<{ value: AnnotationFilter; label: string }> = [
  { value: 'all', label: '全部' },
  { value: 'open', label: '待讨论' },
  { value: 'resolved', label: '已解决' },
]

/** 与 AnnotationLayer 保持一致：按 userId 稳定哈希到 8 色 */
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

const totalCount = computed(() => props.total ?? props.annotations.length)

function colorForUser(userId: number): string {
  return USER_COLORS[Math.abs(userId) % USER_COLORS.length]
}

function authorName(annotation: Annotation): string {
  return annotation.author?.nickname || '团队成员'
}

/** 摘要只保留单行文本，换行与连续空白压成空格 */
function excerpt(annotation: Annotation): string {
  return (annotation.selection?.text ?? '').replace(/\s+/g, ' ').trim()
}

function commentCount(annotation: Annotation): number {
  return annotation.comments?.length ?? 0
}

function statusLabel(status: AnnotationStatus): string {
  switch (status) {
    case 'resolved':
      return '已解决'
    case 'converted_to_task':
      return '已转任务'
    default:
      return '待讨论'
  }
}

function statusClass(status: AnnotationStatus): string {
  switch (status) {
    case 'resolved':
      return 'bg-emerald-50 text-emerald-600 dark:bg-emerald-500/10 dark:text-emerald-300'
    case 'converted_to_task':
      return 'bg-blue-50 text-blue-600 dark:bg-blue-500/10 dark:text-blue-300'
    default:
      return 'bg-amber-50 text-amber-600 dark:bg-amber-500/10 dark:text-amber-300'
  }
}

const emptyText = computed(() => {
  // 移动端不允许创建批注，空态不再提示“选中文字添加”
  if (props.isMobile) return '暂无可查看的批注'
  switch (props.filter) {
    case 'open':
      return '没有待讨论的批注。'
    case 'resolved':
      return '没有已解决的批注。'
    default:
      return '暂无批注。在报告中选中文字即可添加批注。'
  }
})
</script>

<template>
  <div class="flex h-full min-h-0 flex-col">
    <div
      class="flex h-14 flex-shrink-0 items-center justify-between border-b border-neutral-200 px-4 dark:border-neutral-800"
    >
      <div class="flex items-center gap-2">
        <ChatBubbleLeftRightIcon class="h-4 w-4 text-brand-500 dark:text-brand-400" />
        <span class="text-sm font-semibold text-neutral-900 dark:text-neutral-100">
          批注（{{ totalCount }}）
        </span>
      </div>
      <button
        type="button"
        class="inline-flex h-7 w-7 items-center justify-center rounded-md text-neutral-400 transition-colors hover:bg-neutral-100 hover:text-neutral-700 dark:hover:bg-neutral-800 dark:hover:text-neutral-200"
        title="关闭批注"
        aria-label="关闭批注"
        @click="emit('close')"
      >
        <XMarkIcon class="h-4 w-4" />
      </button>
    </div>

    <div class="flex-shrink-0 px-4 pt-3">
      <div class="flex rounded-lg bg-neutral-100 p-0.5 dark:bg-neutral-800">
        <button
          v-for="item in FILTERS"
          :key="item.value"
          type="button"
          :class="[
            'flex-1 rounded-md px-2 py-1 text-xs font-medium transition-colors',
            filter === item.value
              ? 'bg-white text-neutral-900 shadow-sm dark:bg-neutral-700 dark:text-white'
              : 'text-neutral-500 hover:text-neutral-700 dark:text-neutral-400 dark:hover:text-neutral-200',
          ]"
          @click="emit('update:filter', item.value)"
        >
          {{ item.label }}
        </button>
      </div>
    </div>

    <div class="flex flex-shrink-0 items-center justify-between px-4 py-2.5">
      <span class="text-xs text-neutral-500 dark:text-neutral-400">隐藏已解决</span>
      <button
        type="button"
        role="switch"
        :aria-checked="hideResolved"
        aria-label="隐藏已解决批注"
        :class="[
          'relative h-5 w-9 rounded-full transition-colors',
          hideResolved ? 'bg-brand-500' : 'bg-neutral-300 dark:bg-neutral-600',
        ]"
        @click="emit('update:hide-resolved', !hideResolved)"
      >
        <span
          :class="[
            'absolute left-0.5 top-0.5 h-4 w-4 rounded-full bg-white shadow transition-transform',
            hideResolved ? 'translate-x-4' : 'translate-x-0',
          ]"
        />
      </button>
    </div>

    <div class="min-h-0 flex-1 overflow-y-auto px-2 pb-4">
      <p
        v-if="annotations.length === 0"
        class="px-3 py-10 text-center text-xs leading-relaxed text-neutral-400"
      >
        {{ emptyText }}
      </p>

      <button
        v-for="annotation in annotations"
        :key="annotation.id"
        type="button"
        :class="[
          'mb-1 flex w-full items-start gap-2.5 rounded-lg px-3 py-2.5 text-left transition-colors',
          annotation.id === activeId
            ? 'bg-brand-50 ring-1 ring-inset ring-brand-200 dark:bg-brand-500/10 dark:ring-brand-500/30'
            : 'hover:bg-neutral-100 dark:hover:bg-neutral-800',
        ]"
        @click="emit('select', annotation.id)"
      >
        <span
          class="mt-1 h-2.5 w-2.5 flex-shrink-0 rounded-full"
          :style="{ backgroundColor: colorForUser(annotation.userId) }"
        />
        <span class="min-w-0 flex-1">
          <span
            class="line-clamp-2 block text-sm leading-snug text-neutral-800 dark:text-neutral-100"
            :title="annotation.selection?.text"
          >
            {{ excerpt(annotation) || '（无选中文本）' }}
          </span>
          <span class="mt-1.5 flex flex-wrap items-center gap-x-2 gap-y-1 text-[11px] text-neutral-400">
            <span class="max-w-[100px] truncate">{{ authorName(annotation) }}</span>
            <span>{{ formatRelativeTime(annotation.createdAt) }}</span>
            <span class="inline-flex items-center gap-0.5">
              <ChatBubbleLeftIcon class="h-3 w-3" />
              {{ commentCount(annotation) }}
            </span>
            <span
              :class="['ml-auto rounded px-1.5 py-0.5 font-medium', statusClass(annotation.status)]"
            >
              {{ statusLabel(annotation.status) }}
            </span>
          </span>
        </span>
      </button>
    </div>
  </div>
</template>
