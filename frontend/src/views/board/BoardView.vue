<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useMediaQuery } from '@vueuse/core'
import { useProjectStore } from '@/stores/project'
import { useBoard } from '@/composables/useBoard'
import { usePermission } from '@/composables/usePermission'
import { toast } from '@/utils/feedback'
import { ClockIcon, PlusIcon, XMarkIcon } from '@heroicons/vue/24/outline'
import PageHeader from '@/components/ui/PageHeader.vue'
import AppButton from '@/components/ui/AppButton.vue'
import ActivityFeed from '@/components/board/ActivityFeed.vue'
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
  activities,
  loading,
  activitiesLoading,
  hasMoreActivities,
  load,
  loadMembers,
  loadActivities,
  loadMoreActivities,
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

/** lg（≥1024px）及以上显示四列；移动端只渲染当前状态列并禁用拖拽 */
const isDesktop = useMediaQuery('(min-width: 1024px)')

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
// 只保存 id，任务对象始终从看板数据实时解析：WS 远端更新会同步到抽屉，
// 远端子任务/任务被删除时 selectedTask 变为 null，抽屉随之关闭。
const selectedTaskId = ref<number | null>(null)
const selectedTask = computed<BoardTask | null>(() =>
  selectedTaskId.value == null ? null : (findTask(selectedTaskId.value) ?? null),
)

watch(selectedTask, (task) => {
  if (!task && selectedTaskId.value != null) selectedTaskId.value = null
})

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
  selectedTaskId.value = task.id
}

// —— 团队活动流抽屉 ——
const showActivityPanel = ref(false)

/** 每次打开都重新拉取首屏 20 条，保证不会漏掉离线期间的活动 */
async function openActivityPanel(): Promise<void> {
  showActivityPanel.value = true
  if (!activitiesLoading.value) await loadActivities()
}

function handleActivitySelect(entityId: number): void {
  const task = findTask(entityId)
  if (!task) {
    toast.info('该任务不在当前项目中')
    return
  }
  showActivityPanel.value = false
  openTask(task)
}

function handleTaskUpdated(task: BoardTask): void {
  // 只看板数据源，抽屉通过 selectedTask 计算属性自动指向最新对象
  applyTask(task)
}

async function handleTaskDeleted(taskId: number): Promise<void> {
  try {
    await deleteTask(taskId)
    selectedTaskId.value = null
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
    // load 替换了 columns，子任务计数由计算属性从最新列数据得出
    selectedTaskId.value = parent.id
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

        <AppButton variant="secondary" @click="openActivityPanel">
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
      <template v-for="col in COLUMN_META" :key="col.status">
        <div v-if="isDesktop || activeStatus === col.status">
          <BoardColumn
            :status="col.status"
            :label="col.label"
            :tasks="columns[col.status]"
            :editable="canEditContent"
            :draggable="isDesktop"
            @update:tasks="setColumn(col.status, $event)"
            @add="openCreate"
            @open="openTask"
            @start="handleDragStart"
            @move="handleMove"
          />
        </div>
      </template>
    </div>

    <!-- 移动端底部状态 tab -->
    <nav class="fixed inset-x-0 bottom-0 z-30 flex border-t border-[color:var(--color-border)] bg-[color:var(--color-surface)] lg:hidden">
      <button
        v-for="col in COLUMN_META"
        :key="col.status"
        type="button"
        :aria-current="activeStatus === col.status ? 'page' : undefined"
        :class="[
          'flex flex-1 flex-col items-center gap-0.5 py-2.5 text-xs transition-colors',
          activeStatus === col.status
            ? 'font-medium text-brand-600 dark:text-brand-300'
            : 'text-neutral-500 dark:text-neutral-400',
        ]"
        @click="activeStatus = col.status"
      >
        <span>{{ col.label }}</span>
        <span
          :class="[
            'mt-0.5 rounded-full px-1.5 text-[10px]',
            activeStatus === col.status
              ? 'bg-brand-100 text-brand-700 dark:bg-brand-500/20 dark:text-brand-300'
              : 'text-neutral-400',
          ]"
        >
          {{ columns[col.status].length }}
        </span>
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
      @close="selectedTaskId = null"
      @updated="handleTaskUpdated"
      @deleted="handleTaskDeleted"
      @create-subtask="handleCreateSubtask"
    />

    <!-- 团队活动流抽屉：桌面 360px，移动端全屏 -->
    <Teleport to="body">
      <transition name="fade">
        <div v-if="showActivityPanel" class="fixed inset-0 z-[1000] flex justify-end">
          <div class="absolute inset-0 bg-neutral-900/50 backdrop-blur-sm" @click="showActivityPanel = false" />

          <aside
            class="relative flex h-full w-full flex-col overflow-hidden bg-[color:var(--color-surface-elevated)] shadow-overlay sm:w-[360px]"
          >
            <header
              class="flex flex-shrink-0 items-center justify-between gap-3 border-b border-[color:var(--color-border)] px-4 py-3"
            >
              <div class="flex items-center gap-2">
                <ClockIcon class="h-4 w-4 text-brand-500 dark:text-brand-400" />
                <span class="text-sm font-semibold text-neutral-900 dark:text-neutral-100">活动流</span>
              </div>
              <button
                type="button"
                class="rounded p-1 text-neutral-400 transition-colors hover:bg-neutral-100 hover:text-neutral-700 dark:hover:bg-neutral-800 dark:hover:text-neutral-200"
                title="关闭"
                @click="showActivityPanel = false"
              >
                <XMarkIcon class="h-5 w-5" />
              </button>
            </header>

            <div class="min-h-0 flex-1 overflow-hidden">
              <ActivityFeed
                :activities="activities"
                :loading="activitiesLoading"
                :has-more="hasMoreActivities"
                :project-id="projectId"
                @load-more="loadMoreActivities"
                @select="handleActivitySelect"
              />
            </div>
          </aside>
        </div>
      </transition>
    </Teleport>
  </div>
</template>
