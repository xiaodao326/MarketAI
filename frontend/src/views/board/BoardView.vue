<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useProjectStore } from '@/stores/project'
import { useBoard } from '@/composables/useBoard'
import { usePermission } from '@/composables/usePermission'
import { toast } from '@/utils/feedback'
import { ClockIcon, PlusIcon } from '@heroicons/vue/24/outline'
import PageHeader from '@/components/ui/PageHeader.vue'
import AppButton from '@/components/ui/AppButton.vue'
import BoardColumn from '@/components/board/BoardColumn.vue'
import CreateTaskModal from '@/components/board/CreateTaskModal.vue'
import type { BoardStatus, BoardTask } from '@/types/board'
import type { TeamMember } from '@/types/team'

const route = useRoute()
const router = useRouter()
const projectStore = useProjectStore()
const { canEditContent } = usePermission()

const projectId = computed(() => Number(route.params.id))
const project = computed(() => projectStore.currentProject)

const {
  columns,
  members,
  loading,
  load,
  loadMembers,
  createTask,
  moveTask,
  connect,
  disconnect,
  findTask,
  captureSnapshot,
} = useBoard(projectId)

interface ColumnMeta {
  status: BoardStatus
  label: string
}

const COLUMN_META: ColumnMeta[] = [
  { status: 'todo', label: '待办' },
  { status: 'in_progress', label: '进行中' },
  { status: 'review', label: '待审核' },
  { status: 'done', label: '已完成' },
]

/** 移动端当前展示的单列 */
const activeStatus = ref<BoardStatus>('todo')

const totalTasks = computed(() =>
  COLUMN_META.reduce((sum, col) => sum + columns.value[col.status].length, 0),
)

const showCreateModal = ref(false)
const createStatus = ref<BoardStatus>('todo')

function setColumn(status: BoardStatus, tasks: BoardTask[]): void {
  columns.value[status] = tasks
}

function openCreate(status: BoardStatus = 'todo'): void {
  if (!canEditContent.value) return
  createStatus.value = status
  showCreateModal.value = true
}

function handleCreated(): void {
  showCreateModal.value = false
  toast.success('任务已创建')
}

/** 拖拽开始：必须在 vue-draggable-plus 改写数组前保存回滚快照 */
function handleDragStart(): void {
  captureSnapshot()
}

function handleMove(payload: {
  taskId: number
  fromStatus: BoardStatus
  toStatus: BoardStatus
  newIndex: number
}): void {
  const task = findTask(payload.taskId)
  if (!task) return
  void moveTask(task, payload.toStatus, payload.newIndex)
}

function memberInitial(member: TeamMember): string {
  const name = member.nickname || member.email || '?'
  return name.charAt(0).toUpperCase()
}

onMounted(async () => {
  if (!projectStore.currentProject || projectStore.currentProject.id !== projectId.value) {
    try {
      await projectStore.fetchDetail(projectId.value)
    } catch {
      router.replace('/projects')
      return
    }
  }
  await Promise.all([load(), loadMembers()])
  connect(projectId.value)
})

onBeforeUnmount(() => {
  disconnect()
})
</script>

<template>
  <div class="mx-auto max-w-[1600px] pb-24 lg:pb-0">
    <PageHeader title="项目看板" backable @back="router.push(`/projects/${projectId}`)">
      <template #subtitle>
        <span v-if="project">{{ project.name }} · {{ totalTasks }} 个任务</span>
        <span v-else>拖拽卡片推进任务状态，团队变更实时同步</span>
      </template>
      <template #actions>
        <!-- 成员头像组 -->
        <div v-if="members.length" class="mr-1 flex items-center -space-x-2">
          <template v-for="member in members.slice(0, 5)" :key="member.userId">
            <img
              v-if="member.avatarUrl"
              :src="member.avatarUrl"
              :alt="member.nickname || member.email || '成员'"
              :title="member.nickname || member.email || '成员'"
              class="h-7 w-7 rounded-full object-cover ring-2 ring-[color:var(--color-surface)]"
            />
            <span
              v-else
              :title="member.nickname || member.email || '成员'"
              class="flex h-7 w-7 items-center justify-center rounded-full bg-brand-gradient text-[11px] font-semibold text-white ring-2 ring-[color:var(--color-surface)]"
            >
              {{ memberInitial(member) }}
            </span>
          </template>
          <span
            v-if="members.length > 5"
            class="flex h-7 w-7 items-center justify-center rounded-full bg-neutral-200 text-[10px] font-medium text-neutral-600 ring-2 ring-[color:var(--color-surface)] dark:bg-neutral-700 dark:text-neutral-300"
          >
            +{{ members.length - 5 }}
          </span>
        </div>

        <!-- 活动流本任务仅占位，后续版本接入 -->
        <AppButton variant="secondary" disabled title="活动流即将上线">
          <ClockIcon class="h-4 w-4" />活动流
        </AppButton>

        <AppButton v-if="canEditContent" variant="gradient" @click="openCreate('todo')">
          <PlusIcon class="h-4 w-4" />新增任务
        </AppButton>
      </template>
    </PageHeader>

    <!-- 加载骨架 -->
    <div v-if="loading && totalTasks === 0" class="grid grid-cols-1 items-start gap-4 lg:grid-cols-4">
      <div
        v-for="i in 4"
        :key="i"
        class="rounded-xl border border-[color:var(--color-border)] bg-[color:var(--color-surface-muted)]/40 p-3"
      >
        <div class="ds-skeleton mb-4 h-4 w-24 rounded"></div>
        <div class="space-y-2.5">
          <div v-for="j in 2" :key="j" class="ds-skeleton h-24 rounded-xl"></div>
        </div>
      </div>
    </div>

    <!-- 四列看板（lg）/ 单列 + 底部 tab（移动端） -->
    <div v-else class="grid grid-cols-1 items-start gap-4 lg:grid-cols-4">
      <div
        v-for="col in COLUMN_META"
        :key="col.status"
        :class="[activeStatus === col.status ? 'block' : 'hidden', 'lg:block']"
      >
        <BoardColumn
          :status="col.status"
          :label="col.label"
          :tasks="columns[col.status]"
          :editable="canEditContent"
          @update:tasks="setColumn(col.status, $event)"
          @add="openCreate"
          @start="handleDragStart"
          @move="handleMove"
        />
      </div>
    </div>

    <!-- 移动端底部状态 tab -->
    <nav class="fixed inset-x-0 bottom-0 z-30 flex border-t border-[color:var(--color-border)] bg-[color:var(--color-surface)] lg:hidden">
      <button
        v-for="col in COLUMN_META"
        :key="col.status"
        type="button"
        :class="[
          'flex flex-1 flex-col items-center gap-0.5 py-2.5 text-xs transition-colors',
          activeStatus === col.status
            ? 'font-medium text-brand-600 dark:text-brand-300'
            : 'text-neutral-500 dark:text-neutral-400',
        ]"
        @click="activeStatus = col.status"
      >
        <span>{{ col.label }}</span>
        <span class="text-[10px] text-neutral-400">{{ columns[col.status].length }}</span>
      </button>
    </nav>

    <CreateTaskModal
      v-if="showCreateModal && canEditContent"
      :members="members"
      :create-task="createTask"
      :default-status="createStatus"
      @close="showCreateModal = false"
      @created="handleCreated"
    />
  </div>
</template>
