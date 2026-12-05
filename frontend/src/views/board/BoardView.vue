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
import TaskDetailDrawer from '@/components/board/TaskDetailDrawer.vue'
import type { BoardStatus, BoardTask, BoardUser } from '@/types/board'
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
  deleteTask,
  moveTask,
  applyTask,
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

// —— 任务详情抽屉 ——
const selectedTask = ref<BoardTask | null>(null)

const allTasks = computed<BoardTask[]>(() =>
  COLUMN_META.flatMap((col) => columns.value[col.status]),
)

/** 团队 store 的成员字段是 userId，抽屉统一使用 BoardUser 结构 */
const boardMembers = computed<BoardUser[]>(() =>
  members.value.map((member) => ({
    id: member.userId,
    nickname: member.nickname,
    avatarUrl: member.avatarUrl,
  })),
)

const subtasks = computed<BoardTask[]>(() => {
  const parentId = selectedTask.value?.id
  if (!parentId) return []
  return allTasks.value
    .filter((task) => task.parentTaskId === parentId)
    .sort((a, b) => a.position - b.position || a.id - b.id)
})

function openTask(task: BoardTask): void {
  selectedTask.value = task
}

function handleTaskUpdated(task: BoardTask): void {
  applyTask(task)
  if (selectedTask.value?.id === task.id) selectedTask.value = task
}

async function handleTaskDeleted(taskId: number): Promise<void> {
  try {
    await deleteTask(taskId)
    selectedTask.value = null
    toast.success('任务已删除')
  } catch (e) {
    toast.error(e instanceof Error ? e.message : '删除任务失败')
  }
}

async function handleCreateSubtask(title: string): Promise<void> {
  const parent = selectedTask.value
  if (!parent) return
  try {
    await createTask({
      title,
      parentTaskId: parent.id,
      status: 'todo',
      category: parent.category,
      priority: 'normal',
    })
    toast.success('子任务已创建')
    await load()
    // load 替换了 columns，重新指向最新的父任务对象以刷新子任务计数
    selectedTask.value = findTask(parent.id) ?? null
  } catch (e) {
    toast.error(e instanceof Error ? e.message : '子任务创建失败')
  }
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
          @open="openTask"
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

    <TaskDetailDrawer
      v-if="selectedTask"
      :key="selectedTask.id"
      :task="selectedTask"
      :members="boardMembers"
      :subtasks="subtasks"
      :project-id="projectId"
      @close="selectedTask = null"
      @updated="handleTaskUpdated"
      @deleted="handleTaskDeleted"
      @create-subtask="handleCreateSubtask"
    />
  </div>
</template>
