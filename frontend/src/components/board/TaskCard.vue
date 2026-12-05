<script setup lang="ts">
import { computed } from 'vue'
import dayjs from 'dayjs'
import {
  CalendarDaysIcon,
  ChatBubbleLeftIcon,
  QueueListIcon,
  SparklesIcon,
} from '@heroicons/vue/24/outline'
import type { BoardCategory, BoardPriority, BoardTask } from '@/types/board'

const props = defineProps<{ task: BoardTask }>()
const emit = defineEmits<{ open: [] }>()

/** 左侧 4px 优先级色条 */
const PRIORITY_BAR: Record<BoardPriority, string> = {
  urgent: 'bg-red-500',
  high: 'bg-orange-500',
  normal: 'bg-brand-500',
  low: 'bg-neutral-400',
}

/** 分类标签配色 */
const CATEGORY_META: Record<BoardCategory, { label: string; cls: string }> = {
  research: { label: '研究', cls: 'bg-brand-50 text-brand-700 dark:bg-brand-500/10 dark:text-brand-300' },
  competitor: { label: '竞品', cls: 'bg-emerald-50 text-emerald-700 dark:bg-emerald-500/10 dark:text-emerald-300' },
  persona: { label: '画像', cls: 'bg-brand-50 text-brand-700 dark:bg-brand-500/10 dark:text-brand-300' },
  strategy: { label: '策略', cls: 'bg-amber-50 text-amber-700 dark:bg-amber-500/10 dark:text-amber-300' },
  report: { label: '报告', cls: 'bg-brand-50 text-brand-700 dark:bg-brand-500/10 dark:text-brand-300' },
  tech: { label: '技术', cls: 'bg-accent-50 text-accent-700 dark:bg-accent-500/10 dark:text-accent-300' },
  custom: { label: '自定义', cls: 'bg-neutral-100 text-neutral-600 dark:bg-neutral-700/40 dark:text-neutral-300' },
}

const category = computed(() => CATEGORY_META[props.task.category] ?? CATEGORY_META.custom)
const priorityBar = computed(() => PRIORITY_BAR[props.task.priority] ?? PRIORITY_BAR.normal)

/** 剥离 TipTap 输出的 HTML 标签并截断为 80 字，不直接渲染 HTML */
const descriptionSummary = computed(() => {
  const html = props.task.description
  if (!html) return ''
  const doc = new DOMParser().parseFromString(html, 'text/html')
  const text = (doc.body.textContent || '').replace(/\s+/g, ' ').trim()
  if (!text) return ''
  return text.length > 80 ? `${text.slice(0, 80)}…` : text
})

const assigneeInitial = computed(() => {
  const name = props.task.assignee?.nickname || ''
  return name.charAt(0).toUpperCase() || '?'
})

const dueInfo = computed(() => {
  if (!props.task.dueDate) return null
  const due = dayjs(props.task.dueDate)
  const overdue = props.task.status !== 'done' && due.isBefore(dayjs(), 'day')
  return { text: due.format('MM-DD'), overdue }
})
</script>

<template>
  <div
    :data-task-id="task.id"
    class="group relative cursor-pointer overflow-hidden rounded-xl border border-[color:var(--color-border)] bg-[color:var(--color-surface)] p-3 pl-4 shadow-sm transition-all duration-150 hover:-translate-y-px hover:border-brand-200 hover:shadow-card-hover dark:hover:border-brand-700"
    @click="emit('open')"
  >
    <!-- 优先级色条 -->
    <span :class="['absolute inset-y-0 left-0 w-1', priorityBar]" />

    <div class="flex items-start justify-between gap-2">
      <span :class="['inline-flex items-center rounded px-1.5 py-0.5 text-[11px] font-medium', category.cls]">
        {{ category.label }}
      </span>
      <SparklesIcon
        v-if="task.aiAssisted"
        class="w-4 h-4 flex-shrink-0 text-brand-500 dark:text-brand-400"
        title="AI 辅助生成"
      />
    </div>

    <p class="mt-2 text-sm font-medium leading-snug text-neutral-900 dark:text-neutral-100 line-clamp-2">
      {{ task.title }}
    </p>
    <p
      v-if="descriptionSummary"
      class="mt-1 text-xs leading-relaxed text-neutral-500 dark:text-neutral-400 line-clamp-2"
    >
      {{ descriptionSummary }}
    </p>

    <div class="mt-3 flex items-center justify-between gap-2">
      <div class="flex items-center gap-1.5 min-w-0">
        <img
          v-if="task.assignee?.avatarUrl"
          :src="task.assignee.avatarUrl"
          :alt="task.assignee.nickname || '负责人'"
          class="h-6 w-6 flex-shrink-0 rounded-full object-cover"
        />
        <span
          v-else-if="task.assignee"
          class="flex h-6 w-6 flex-shrink-0 items-center justify-center rounded-full bg-brand-gradient text-[10px] font-semibold text-white"
        >
          {{ assigneeInitial }}
        </span>
        <span
          v-else
          class="flex h-6 w-6 flex-shrink-0 items-center justify-center rounded-full border border-dashed border-[color:var(--color-border)] text-[10px] text-neutral-400"
        >
          ?
        </span>
        <span class="truncate text-xs text-neutral-500 dark:text-neutral-400">
          {{ task.assignee?.nickname || '未指派' }}
        </span>
      </div>

      <div class="flex flex-shrink-0 items-center gap-2 text-[11px] text-neutral-400">
        <span
          v-if="dueInfo"
          :class="['inline-flex items-center gap-0.5', dueInfo.overdue && 'text-red-500 font-medium']"
          :title="dueInfo.overdue ? '已逾期' : '截止日期'"
        >
          <CalendarDaysIcon class="h-3.5 w-3.5" />{{ dueInfo.text }}
        </span>
        <span v-if="task.commentCount > 0" class="inline-flex items-center gap-0.5" title="评论数">
          <ChatBubbleLeftIcon class="h-3.5 w-3.5" />{{ task.commentCount }}
        </span>
        <span v-if="task.subtaskCount > 0" class="inline-flex items-center gap-0.5" title="子任务数">
          <QueueListIcon class="h-3.5 w-3.5" />{{ task.subtaskCount }}
        </span>
      </div>
    </div>
  </div>
</template>
