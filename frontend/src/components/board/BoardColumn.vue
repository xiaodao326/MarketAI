<script setup lang="ts">
import { VueDraggable } from 'vue-draggable-plus'
import type { SortableEvent } from 'vue-draggable-plus'
import { PlusIcon } from '@heroicons/vue/24/outline'
import TaskCard from './TaskCard.vue'
import type { BoardStatus, BoardTask } from '@/types/board'

const props = withDefaults(
  defineProps<{
    status: BoardStatus
    label: string
    /** 是否允许编辑（显示列内新增按钮）；拖拽由 draggable 单独控制 */
    editable?: boolean
    /** 移动端关闭拖拽，改由详情抽屉修改状态 */
    draggable?: boolean
  }>(),
  { editable: true, draggable: true },
)

const tasks = defineModel<BoardTask[]>('tasks', { required: true })

const emit = defineEmits<{
  start: [payload: { taskId: number; fromStatus: BoardStatus; oldIndex: number }]
  move: [payload: { taskId: number; fromStatus: BoardStatus; toStatus: BoardStatus; newIndex: number }]
  open: [task: BoardTask]
  add: [status: BoardStatus]
}>()

/** 列标题状态圆点配色 */
const STATUS_DOT: Record<BoardStatus, string> = {
  todo: 'bg-neutral-400',
  in_progress: 'bg-brand-500',
  review: 'bg-amber-500',
  done: 'bg-emerald-500',
}

/** 拖拽开始时通知父组件拍快照；此时 v-model 数组还未被 vue-draggable-plus 改写 */
function handleStart(event: SortableEvent): void {
  if (!event.item) return
  const taskId = Number((event.item as HTMLElement).dataset.taskId)
  if (!Number.isFinite(taskId)) return
  emit('start', { taskId, fromStatus: props.status, oldIndex: event.oldIndex ?? -1 })
}

function handleEnd(event: SortableEvent): void {
  if (!event.item || event.newIndex == null) return
  const taskId = Number((event.item as HTMLElement).dataset.taskId)
  if (!Number.isFinite(taskId)) return
  const toEl = event.to as HTMLElement | undefined
  const toStatus =
    (toEl?.closest('[data-board-status]')?.getAttribute('data-board-status') as BoardStatus | null) ??
    props.status
  emit('move', { taskId, fromStatus: props.status, toStatus, newIndex: event.newIndex })
}
</script>

<template>
  <section class="flex flex-col rounded-xl border border-[color:var(--color-border)] bg-[color:var(--color-surface-muted)]/40">
    <header class="flex items-center justify-between gap-2 border-b border-[color:var(--color-border)] px-3 py-2.5">
      <div class="flex min-w-0 items-center gap-2">
        <span :class="['h-2 w-2 flex-shrink-0 rounded-full', STATUS_DOT[status]]" />
        <h3 class="truncate text-sm font-semibold text-neutral-800 dark:text-neutral-100">{{ label }}</h3>
        <span class="rounded-full bg-neutral-200/70 px-1.5 py-0.5 text-[11px] text-neutral-600 dark:bg-neutral-700/60 dark:text-neutral-300">
          {{ tasks.length }}
        </span>
      </div>
      <button
        v-if="editable"
        type="button"
        class="flex h-6 w-6 items-center justify-center rounded text-neutral-400 transition-colors hover:bg-neutral-200/70 hover:text-brand-600 dark:hover:bg-neutral-700/60 dark:hover:text-brand-300"
        title="新增任务"
        @click="emit('add', status)"
      >
        <PlusIcon class="h-4 w-4" />
      </button>
    </header>

    <div :data-board-status="status" class="relative flex-1 p-2">
      <div
        v-if="!tasks.length"
        class="pointer-events-none absolute inset-2 flex items-center justify-center rounded-lg border-2 border-dashed border-[color:var(--color-border)] text-xs text-neutral-400"
      >
        {{ editable && draggable ? '拖拽任务到这里' : '暂无任务' }}
      </div>
      <VueDraggable
        v-model="tasks"
        group="board"
        :animation="150"
        :disabled="!editable || !draggable"
        ghost-class="opacity-40"
        chosen-class="ring-2 ring-brand-400"
        drag-class="rotate-2 scale-105 opacity-80 shadow-2xl"
        class="min-h-[120px] space-y-2.5"
        @start="handleStart"
        @end="handleEnd"
      >
        <TaskCard v-for="task in tasks" :key="task.id" :task="task" @open="emit('open', task)" />
      </VueDraggable>
    </div>
  </section>
</template>
