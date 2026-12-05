<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { RouterLink } from 'vue-router'
import dayjs from 'dayjs'
import { EditorContent, useEditor } from '@tiptap/vue-3'
import StarterKit from '@tiptap/starter-kit'
import {
  LinkIcon,
  PlusIcon,
  TrashIcon,
  XMarkIcon,
} from '@heroicons/vue/24/outline'
import AppButton from '@/components/ui/AppButton.vue'
import MentionInput from './MentionInput.vue'
import CommentItem from './CommentItem.vue'
import { boardApi } from '@/api/board'
import type { UpdateBoardTaskPayload } from '@/api/board'
import { reportApi } from '@/api/report'
import { personaApi } from '@/api/persona'
import { competitorApi } from '@/api/competitor'
import { usePermission } from '@/composables/usePermission'
import { useTeamStore } from '@/stores/team'
import { confirm, toast } from '@/utils/feedback'
import type {
  ActivityLog,
  BoardCategory,
  BoardComment,
  BoardPriority,
  BoardStatus,
  BoardTask,
  BoardUser,
} from '@/types/board'
import type { ReportSummary } from '@/types/report'
import type { Persona } from '@/types/persona'
import type { Competitor } from '@/types/competitor'

const props = defineProps<{
  task: BoardTask | null
  members: BoardUser[]
  subtasks: BoardTask[]
  projectId: number
}>()

const emit = defineEmits<{
  close: []
  updated: [task: BoardTask]
  deleted: [taskId: number]
  'create-subtask': [title: string]
}>()

const { canEditContent } = usePermission()
const teamStore = useTeamStore()

const STATUS_OPTIONS: { value: BoardStatus; label: string }[] = [
  { value: 'todo', label: '待办' },
  { value: 'in_progress', label: '进行中' },
  { value: 'review', label: '待审核' },
  { value: 'done', label: '已完成' },
]

const CATEGORY_OPTIONS: { value: BoardCategory; label: string }[] = [
  { value: 'research', label: '研究' },
  { value: 'competitor', label: '竞品' },
  { value: 'persona', label: '用户画像' },
  { value: 'strategy', label: '策略' },
  { value: 'report', label: '报告' },
  { value: 'tech', label: '技术' },
  { value: 'custom', label: '自定义' },
]

const PRIORITY_OPTIONS: { value: BoardPriority; label: string }[] = [
  { value: 'low', label: '低' },
  { value: 'normal', label: '普通' },
  { value: 'high', label: '高' },
  { value: 'urgent', label: '紧急' },
]

const form = reactive({
  title: props.task?.title ?? '',
  status: (props.task?.status ?? 'todo') as BoardStatus,
  category: (props.task?.category ?? 'research') as BoardCategory,
  priority: (props.task?.priority ?? 'normal') as BoardPriority,
  assigneeId: props.task?.assignee?.id ?? (null as number | null),
  dueDate: props.task?.dueDate ?? '',
  aiAssisted: props.task?.aiAssisted ?? false,
  relatedReportId: props.task?.relatedReportId ?? (null as number | null),
  relatedPersonaId: props.task?.relatedPersonaId ?? (null as number | null),
  relatedCompetitorId: props.task?.relatedCompetitorId ?? (null as number | null),
})

const savedTitle = ref(props.task?.title ?? '')
const descriptionHtml = ref(props.task?.description ?? '')
const savingIndicator = ref(false)
const visible = ref(true)

let closing = false

// TipTap v3 用 undoRedo 关闭内置历史，与报告编辑器保持一致
const editor = useEditor({
  extensions: [StarterKit.configure({ undoRedo: false })],
  content: props.task?.description ?? '',
  editable: canEditContent.value,
  onUpdate: ({ editor: instance }) => {
    descriptionHtml.value = instance.getHTML()
    scheduleDescriptionSave()
  },
})

/** TipTap 空文档会返回 <p></p>，空内容按 null 提交以便清空描述 */
function normalizeDescription(html: string): string | null {
  if (!html) return null
  const doc = new DOMParser().parseFromString(html, 'text/html')
  const text = (doc.body.textContent || '').trim()
  const hasBlock = doc.body.querySelector('img, ul, ol, blockquote, pre') !== null
  return text.length > 0 || hasBlock ? html : null
}

let saving = false
let pendingSave = false
let descTimer: ReturnType<typeof setTimeout> | null = null

function buildPayload(): UpdateBoardTaskPayload | null {
  const task = props.task
  if (!task) return null
  const title = form.title.trim()
  if (!title) return null
  return {
    title,
    description: normalizeDescription(descriptionHtml.value),
    status: form.status,
    category: form.category,
    priority: form.priority,
    assigneeId: form.assigneeId,
    dueDate: form.dueDate || null,
    aiAssisted: form.aiAssisted,
    parentTaskId: task.parentTaskId,
    relatedReportId: form.relatedReportId,
    relatedPersonaId: form.relatedPersonaId,
    relatedCompetitorId: form.relatedCompetitorId,
  }
}

/** 全量保存当前可编辑字段；保存期间的变更排队，完成后只再提交一次最新值 */
async function persist(): Promise<void> {
  if (!props.task || !canEditContent.value) return
  if (saving) {
    pendingSave = true
    return
  }
  const payload = buildPayload()
  if (!payload) {
    toast.warning('任务标题不能为空')
    form.title = savedTitle.value
    return
  }

  const taskId = props.task.id
  saving = true
  savingIndicator.value = true
  try {
    const updated = await boardApi.updateTask(taskId, payload)
    savedTitle.value = updated.title
    emit('updated', updated)
  } catch (e) {
    toast.error(e instanceof Error ? e.message : '任务保存失败')
  } finally {
    saving = false
    savingIndicator.value = false
    if (pendingSave) {
      pendingSave = false
      void persist()
    }
  }
}

function scheduleDescriptionSave(): void {
  if (!canEditContent.value) return
  if (descTimer) clearTimeout(descTimer)
  descTimer = setTimeout(() => {
    descTimer = null
    void persist()
  }, 800)
}

function flushDescriptionSave(): void {
  if (!descTimer) return
  clearTimeout(descTimer)
  descTimer = null
  void persist()
}

function handleTitleBlur(): void {
  const title = form.title.trim()
  if (!title) {
    form.title = savedTitle.value
    toast.warning('任务标题不能为空')
    return
  }
  form.title = title
  if (title !== savedTitle.value) void persist()
}

function handleTitleEnter(): void {
  const active = document.activeElement as HTMLElement | null
  active?.blur()
}

// —— 关联资源：抽屉打开时加载一次，下拉可清空 ——
const reports = ref<ReportSummary[]>([])
const personas = ref<Persona[]>([])
const competitors = ref<Competitor[]>([])

async function loadRelatedResources(): Promise<void> {
  try {
    const [reportPage, personaList, competitorList] = await Promise.all([
      reportApi.list({ projectId: props.projectId, size: 100 }),
      personaApi.listByProject(props.projectId),
      competitorApi.listByProject(props.projectId),
    ])
    reports.value = reportPage.records
    personas.value = personaList
    competitors.value = competitorList
  } catch {
    toast.error('关联资源加载失败')
  }
}

const selectedReport = computed(
  () => reports.value.find((item) => item.id === form.relatedReportId) ?? null,
)
const selectedPersona = computed(
  () => personas.value.find((item) => item.id === form.relatedPersonaId) ?? null,
)
const selectedCompetitor = computed(
  () => competitors.value.find((item) => item.id === form.relatedCompetitorId) ?? null,
)

// —— 评论 ——
const comments = ref<BoardComment[]>([])
const commentsLoading = ref(false)
const commentDraft = ref('')
const postingComment = ref(false)

async function loadComments(): Promise<void> {
  if (!props.task) return
  commentsLoading.value = true
  try {
    comments.value = await boardApi.listComments(props.task.id)
  } catch {
    toast.error('评论加载失败')
  } finally {
    commentsLoading.value = false
  }
}

/**
 * 提交评论后只追加服务端返回的评论；评论数由看板 WebSocket 的
 * comment_added 消息统一 +1，这里不再本地自增，避免重复计数。
 */
async function submitComment(): Promise<void> {
  const content = commentDraft.value.trim()
  if (!content || postingComment.value || !props.task) return
  const taskId = props.task.id
  postingComment.value = true
  try {
    const created = await boardApi.createComment(taskId, { content })
    const now = new Date().toISOString()
    comments.value = [
      ...comments.value,
      {
        ...created,
        // POST 返回的实体可能未回读数据库默认时间，前端补齐
        createdAt: created.createdAt ?? now,
        updatedAt: created.updatedAt ?? created.createdAt ?? now,
      },
    ]
    commentDraft.value = ''
  } catch (e) {
    toast.error(e instanceof Error ? e.message : '评论提交失败')
  } finally {
    postingComment.value = false
  }
}

// —— 活动历史（完整活动流留给后续任务） ——
const activities = ref<ActivityLog[]>([])
const activitiesLoading = ref(false)

async function loadActivities(): Promise<void> {
  if (!props.task) return
  activitiesLoading.value = true
  try {
    await teamStore.ensureReady()
    const teamId = teamStore.currentTeam?.id
    if (!teamId) return
    const page = await boardApi.listActivities({
      teamId,
      entityType: 'task',
      entityId: props.task.id,
      limit: 20,
    })
    activities.value = page.items
  } catch {
    toast.error('活动历史加载失败')
  } finally {
    activitiesLoading.value = false
  }
}

const ACTION_LABELS: Record<string, string> = {
  created: '创建了任务',
  updated: '更新了任务',
  moved: '移动了任务',
  completed: '完成了任务',
  assigned: '指派了任务',
  commented: '评论了任务',
  deleted: '删除了任务',
  mentioned: '提及了成员',
}

function actionLabel(action: string): string {
  return ACTION_LABELS[action] ?? action
}

function actorName(activity: ActivityLog): string {
  if (activity.actor?.nickname) return activity.actor.nickname
  if (activity.actorType === 'ai') return 'AI'
  if (activity.actorType === 'system') return '系统'
  return '团队成员'
}

function activityTime(value: string | null): string {
  return value ? dayjs(value).format('MM-DD HH:mm') : ''
}

const SUBTASK_STATUS_LABELS: Record<BoardStatus, string> = {
  todo: '待办',
  in_progress: '进行中',
  review: '待审核',
  done: '已完成',
}

const subtaskTitle = ref('')

function submitSubtask(): void {
  const title = subtaskTitle.value.trim()
  if (!title) return
  emit('create-subtask', title)
  subtaskTitle.value = ''
}

// —— 关闭与删除 ——
function requestClose(): void {
  if (closing) return
  closing = true
  // 关闭前把未失焦的标题和防抖中的描述一起提交，避免丢失最后一次输入
  const title = form.title.trim()
  const titleDirty = canEditContent.value && !!title && title !== savedTitle.value
  if (title) form.title = title
  const descriptionDirty = descTimer !== null
  if (descTimer) {
    clearTimeout(descTimer)
    descTimer = null
  }
  if (canEditContent.value && props.task && (titleDirty || descriptionDirty)) void persist()
  visible.value = false
  setTimeout(() => emit('close'), 180)
}

async function handleDelete(): Promise<void> {
  if (!props.task || !canEditContent.value) return
  const ok = await confirm(
    `确定删除任务「${props.task.title}」吗？此操作不可恢复。`,
    '删除任务',
    { confirmText: '删除', danger: true, type: 'warning' },
  )
  if (!ok) return
  emit('deleted', props.task.id)
}

function handleEscape(event: KeyboardEvent): void {
  if (event.key === 'Escape') requestClose()
}

onMounted(() => {
  window.addEventListener('keydown', handleEscape)
  void loadRelatedResources()
  void loadComments()
  void loadActivities()
})

onBeforeUnmount(() => {
  window.removeEventListener('keydown', handleEscape)
  flushDescriptionSave()
  editor.value?.destroy()
})
</script>

<template>
  <Teleport to="body">
    <transition name="fade">
      <div v-if="visible && task" class="fixed inset-0 z-[1000] flex justify-end">
        <!-- 遮罩点击关闭 -->
        <div class="absolute inset-0 bg-neutral-900/50 backdrop-blur-sm" @click="requestClose" />

        <aside
          class="relative flex h-full w-full flex-col overflow-hidden bg-[color:var(--color-surface-elevated)] shadow-overlay lg:w-[480px]"
        >
          <!-- Header -->
          <header
            class="flex flex-shrink-0 items-center justify-between gap-3 border-b border-[color:var(--color-border)] px-4 py-3 sm:px-5"
          >
            <div class="flex min-w-0 items-center gap-2">
              <span class="text-sm font-semibold text-neutral-900 dark:text-neutral-100">任务详情</span>
              <span class="truncate text-xs text-neutral-400">#{{ task.id }}</span>
              <span v-if="savingIndicator" class="text-[11px] text-brand-500">保存中…</span>
            </div>
            <button
              type="button"
              class="rounded p-1 text-neutral-400 transition-colors hover:bg-neutral-100 hover:text-neutral-700 dark:hover:bg-neutral-800 dark:hover:text-neutral-200"
              title="关闭"
              @click="requestClose"
            >
              <XMarkIcon class="h-5 w-5" />
            </button>
          </header>

          <!-- Body -->
          <div class="flex-1 space-y-5 overflow-y-auto overscroll-contain px-4 py-4 sm:px-5">
            <!-- 标题与基础字段 -->
            <section class="space-y-3">
              <div>
                <label class="mb-1.5 block text-[13px] font-medium text-neutral-700 dark:text-neutral-300">
                  任务标题
                </label>
                <input
                  v-model="form.title"
                  type="text"
                  maxlength="200"
                  :disabled="!canEditContent"
                  class="w-full rounded-md border border-[color:var(--color-border)] bg-[color:var(--color-surface)] px-3 py-2 text-sm font-medium text-neutral-900 focus:border-brand-500 focus:outline-none focus:ring-2 focus:ring-brand-500/15 disabled:cursor-default disabled:opacity-80 dark:text-neutral-100"
                  @blur="handleTitleBlur"
                  @keyup.enter="handleTitleEnter"
                />
              </div>

              <div class="grid grid-cols-1 gap-3 sm:grid-cols-2">
                <div>
                  <label class="mb-1.5 block text-[13px] font-medium text-neutral-700 dark:text-neutral-300">状态</label>
                  <select
                    v-model="form.status"
                    :disabled="!canEditContent"
                    class="w-full rounded-md border border-[color:var(--color-border)] bg-[color:var(--color-surface)] px-3 py-2 text-sm disabled:cursor-default disabled:opacity-70"
                    @change="persist"
                  >
                    <option v-for="opt in STATUS_OPTIONS" :key="opt.value" :value="opt.value">{{ opt.label }}</option>
                  </select>
                </div>
                <div>
                  <label class="mb-1.5 block text-[13px] font-medium text-neutral-700 dark:text-neutral-300">分类</label>
                  <select
                    v-model="form.category"
                    :disabled="!canEditContent"
                    class="w-full rounded-md border border-[color:var(--color-border)] bg-[color:var(--color-surface)] px-3 py-2 text-sm disabled:cursor-default disabled:opacity-70"
                    @change="persist"
                  >
                    <option v-for="opt in CATEGORY_OPTIONS" :key="opt.value" :value="opt.value">{{ opt.label }}</option>
                  </select>
                </div>
                <div>
                  <label class="mb-1.5 block text-[13px] font-medium text-neutral-700 dark:text-neutral-300">优先级</label>
                  <select
                    v-model="form.priority"
                    :disabled="!canEditContent"
                    class="w-full rounded-md border border-[color:var(--color-border)] bg-[color:var(--color-surface)] px-3 py-2 text-sm disabled:cursor-default disabled:opacity-70"
                    @change="persist"
                  >
                    <option v-for="opt in PRIORITY_OPTIONS" :key="opt.value" :value="opt.value">{{ opt.label }}</option>
                  </select>
                </div>
                <div>
                  <label class="mb-1.5 block text-[13px] font-medium text-neutral-700 dark:text-neutral-300">负责人</label>
                  <select
                    v-model="form.assigneeId"
                    :disabled="!canEditContent"
                    class="w-full rounded-md border border-[color:var(--color-border)] bg-[color:var(--color-surface)] px-3 py-2 text-sm disabled:cursor-default disabled:opacity-70"
                    @change="persist"
                  >
                    <option :value="null">未指派</option>
                    <option v-for="member in members" :key="member.id" :value="member.id">
                      {{ member.nickname || '未命名成员' }}
                    </option>
                  </select>
                </div>
                <div>
                  <label class="mb-1.5 block text-[13px] font-medium text-neutral-700 dark:text-neutral-300">截止日期</label>
                  <input
                    v-model="form.dueDate"
                    type="date"
                    :disabled="!canEditContent"
                    class="w-full rounded-md border border-[color:var(--color-border)] bg-[color:var(--color-surface)] px-3 py-2 text-sm disabled:cursor-default disabled:opacity-70"
                    @change="persist"
                  />
                </div>
                <div class="flex items-end">
                  <label class="flex cursor-pointer items-center gap-2 pb-2 text-sm text-neutral-700 dark:text-neutral-300">
                    <input
                      v-model="form.aiAssisted"
                      type="checkbox"
                      :disabled="!canEditContent"
                      class="h-4 w-4 rounded border-[color:var(--color-border)] text-brand-500 focus:ring-brand-500/30"
                      @change="persist"
                    />
                    AI 辅助生成
                  </label>
                </div>
              </div>
            </section>

            <!-- 描述 -->
            <section>
              <h3 class="mb-1.5 text-[13px] font-medium text-neutral-700 dark:text-neutral-300">任务描述</h3>
              <div class="rounded-lg border border-[color:var(--color-border)] bg-[color:var(--color-surface)] p-3">
                <div
                  v-if="canEditContent && editor"
                  class="mb-2 flex flex-wrap items-center gap-1 border-b border-[color:var(--color-border)] pb-2"
                >
                  <button
                    type="button"
                    title="粗体"
                    class="rounded px-2 py-1 text-xs text-neutral-500 hover:bg-neutral-100 hover:text-neutral-800 dark:hover:bg-neutral-800 dark:hover:text-neutral-200"
                    @click="editor.chain().focus().toggleBold().run()"
                  >
                    <span class="font-bold">B</span>
                  </button>
                  <button
                    type="button"
                    title="斜体"
                    class="rounded px-2 py-1 text-xs text-neutral-500 hover:bg-neutral-100 hover:text-neutral-800 dark:hover:bg-neutral-800 dark:hover:text-neutral-200"
                    @click="editor.chain().focus().toggleItalic().run()"
                  >
                    <span class="italic">I</span>
                  </button>
                  <button
                    type="button"
                    title="无序列表"
                    class="rounded px-2 py-1 text-xs text-neutral-500 hover:bg-neutral-100 hover:text-neutral-800 dark:hover:bg-neutral-800 dark:hover:text-neutral-200"
                    @click="editor.chain().focus().toggleBulletList().run()"
                  >
                    • 列表
                  </button>
                  <button
                    type="button"
                    title="有序列表"
                    class="rounded px-2 py-1 text-xs text-neutral-500 hover:bg-neutral-100 hover:text-neutral-800 dark:hover:bg-neutral-800 dark:hover:text-neutral-200"
                    @click="editor.chain().focus().toggleOrderedList().run()"
                  >
                    1. 列表
                  </button>
                </div>
                <EditorContent :editor="editor" class="board-desc-editor" />
              </div>
            </section>

            <!-- 关联资源 -->
            <section class="space-y-3">
              <h3 class="text-[13px] font-medium text-neutral-700 dark:text-neutral-300">关联资源</h3>

              <div class="grid grid-cols-1 gap-3">
                <div>
                  <label class="mb-1 block text-xs text-neutral-500 dark:text-neutral-400">关联报告</label>
                  <select
                    v-model="form.relatedReportId"
                    :disabled="!canEditContent"
                    class="w-full rounded-md border border-[color:var(--color-border)] bg-[color:var(--color-surface)] px-3 py-2 text-sm disabled:cursor-default disabled:opacity-70"
                    @change="persist"
                  >
                    <option :value="null">不关联</option>
                    <option v-for="report in reports" :key="report.id" :value="report.id">{{ report.title }}</option>
                  </select>
                  <RouterLink
                    v-if="selectedReport"
                    :to="`/reports/${selectedReport.id}/edit`"
                    class="mt-1 inline-flex max-w-full items-center gap-1 truncate text-xs text-brand-600 hover:underline dark:text-brand-300"
                  >
                    <LinkIcon class="h-3 w-3 flex-shrink-0" />打开报告
                  </RouterLink>
                </div>

                <div>
                  <label class="mb-1 block text-xs text-neutral-500 dark:text-neutral-400">关联用户画像</label>
                  <select
                    v-model="form.relatedPersonaId"
                    :disabled="!canEditContent"
                    class="w-full rounded-md border border-[color:var(--color-border)] bg-[color:var(--color-surface)] px-3 py-2 text-sm disabled:cursor-default disabled:opacity-70"
                    @change="persist"
                  >
                    <option :value="null">不关联</option>
                    <option v-for="persona in personas" :key="persona.id" :value="persona.id">{{ persona.name }}</option>
                  </select>
                  <RouterLink
                    v-if="selectedPersona"
                    :to="`/projects/${projectId}/personas`"
                    class="mt-1 inline-flex items-center gap-1 text-xs text-brand-600 hover:underline dark:text-brand-300"
                  >
                    <LinkIcon class="h-3 w-3" />查看画像
                  </RouterLink>
                </div>

                <div>
                  <label class="mb-1 block text-xs text-neutral-500 dark:text-neutral-400">关联竞品</label>
                  <select
                    v-model="form.relatedCompetitorId"
                    :disabled="!canEditContent"
                    class="w-full rounded-md border border-[color:var(--color-border)] bg-[color:var(--color-surface)] px-3 py-2 text-sm disabled:cursor-default disabled:opacity-70"
                    @change="persist"
                  >
                    <option :value="null">不关联</option>
                    <option v-for="competitor in competitors" :key="competitor.id" :value="competitor.id">
                      {{ competitor.name }}
                    </option>
                  </select>
                  <RouterLink
                    v-if="selectedCompetitor"
                    :to="`/projects/${projectId}/competitors`"
                    class="mt-1 inline-flex items-center gap-1 text-xs text-brand-600 hover:underline dark:text-brand-300"
                  >
                    <LinkIcon class="h-3 w-3" />查看竞品
                  </RouterLink>
                </div>
              </div>
            </section>

            <!-- 子任务 -->
            <section>
              <h3 class="mb-2 flex items-center justify-between text-[13px] font-medium text-neutral-700 dark:text-neutral-300">
                <span>子任务</span>
                <span class="text-xs font-normal text-neutral-400">{{ subtasks.length }} 个</span>
              </h3>

              <ul v-if="subtasks.length" class="space-y-1.5">
                <li
                  v-for="subtask in subtasks"
                  :key="subtask.id"
                  class="flex items-center justify-between gap-2 rounded-md border border-[color:var(--color-border)] px-3 py-1.5 text-sm"
                >
                  <span
                    :class="[
                      'min-w-0 truncate',
                      subtask.status === 'done' && 'text-neutral-400 line-through',
                    ]"
                  >
                    {{ subtask.title }}
                  </span>
                  <span class="flex-shrink-0 text-[11px] text-neutral-400">
                    {{ SUBTASK_STATUS_LABELS[subtask.status] }}
                  </span>
                </li>
              </ul>
              <p v-else class="text-xs text-neutral-400">暂无子任务</p>

              <div v-if="canEditContent" class="mt-2 flex items-center gap-2">
                <input
                  v-model="subtaskTitle"
                  type="text"
                  maxlength="200"
                  placeholder="添加子任务标题"
                  class="min-w-0 flex-1 rounded-md border border-[color:var(--color-border)] bg-[color:var(--color-surface)] px-3 py-1.5 text-sm focus:border-brand-500 focus:outline-none focus:ring-2 focus:ring-brand-500/15"
                  @keyup.enter.prevent="submitSubtask"
                />
                <AppButton size="sm" variant="secondary" :disabled="!subtaskTitle.trim()" @click="submitSubtask">
                  <PlusIcon class="h-3.5 w-3.5" />添加
                </AppButton>
              </div>
            </section>

            <!-- 评论 -->
            <section>
              <h3 class="mb-2 text-[13px] font-medium text-neutral-700 dark:text-neutral-300">
                评论 <span class="text-xs font-normal text-neutral-400">{{ comments.length }}</span>
              </h3>

              <div v-if="commentsLoading" class="space-y-2">
                <div class="ds-skeleton h-12 rounded-lg" />
                <div class="ds-skeleton h-12 rounded-lg" />
              </div>
              <div v-else class="space-y-3">
                <CommentItem v-for="comment in comments" :key="comment.id" :comment="comment" />
                <p v-if="comments.length === 0" class="text-xs text-neutral-400">还没有评论，来写下第一条吧</p>
              </div>

              <div v-if="canEditContent" class="mt-3 space-y-2">
                <MentionInput v-model="commentDraft" :members="members" />
                <div class="flex justify-end">
                  <AppButton
                    size="sm"
                    :loading="postingComment"
                    :disabled="!commentDraft.trim()"
                    @click="submitComment"
                  >
                    发表评论
                  </AppButton>
                </div>
              </div>
              <p v-else class="mt-2 text-xs text-neutral-400">只读成员无法发表评论</p>
            </section>

            <!-- 活动历史 -->
            <section>
              <h3 class="mb-2 text-[13px] font-medium text-neutral-700 dark:text-neutral-300">活动历史</h3>
              <div v-if="activitiesLoading" class="space-y-1.5">
                <div class="ds-skeleton h-8 rounded" />
                <div class="ds-skeleton h-8 rounded" />
              </div>
              <ul v-else-if="activities.length" class="space-y-1.5">
                <li
                  v-for="activity in activities"
                  :key="activity.id"
                  class="flex items-start gap-2 text-xs text-neutral-500 dark:text-neutral-400"
                >
                  <span class="mt-1.5 h-1.5 w-1.5 flex-shrink-0 rounded-full bg-neutral-300 dark:bg-neutral-600" />
                  <div class="min-w-0">
                    <span class="font-medium text-neutral-700 dark:text-neutral-300">{{ actorName(activity) }}</span>
                    <span> {{ actionLabel(activity.action) }}</span>
                    <span class="ml-1 text-neutral-400">{{ activityTime(activity.createdAt) }}</span>
                  </div>
                </li>
              </ul>
              <p v-else class="text-xs text-neutral-400">暂无活动记录</p>
            </section>
          </div>

          <!-- Footer：删除（仅可编辑角色） -->
          <footer
            v-if="canEditContent"
            class="flex flex-shrink-0 items-center justify-between border-t border-[color:var(--color-border)] bg-[color:var(--color-surface-muted)]/40 px-4 py-3 sm:px-5"
          >
            <button
              type="button"
              class="inline-flex items-center gap-1.5 rounded-md px-2 py-1.5 text-sm text-red-600 transition-colors hover:bg-red-50 dark:text-red-400 dark:hover:bg-red-500/10"
              @click="handleDelete"
            >
              <TrashIcon class="h-4 w-4" />删除任务
            </button>
            <AppButton size="sm" variant="ghost" @click="requestClose">关闭</AppButton>
          </footer>
        </aside>
      </div>
    </transition>
  </Teleport>
</template>

<style scoped>
.board-desc-editor :deep(.ProseMirror) {
  min-height: 96px;
  outline: none;
  font-size: 14px;
  line-height: 1.7;
}

.board-desc-editor :deep(.ProseMirror p) {
  margin: 0.4rem 0;
}

.board-desc-editor :deep(.ProseMirror p:first-child) {
  margin-top: 0;
}

.board-desc-editor :deep(.ProseMirror ul) {
  list-style: disc;
  padding-left: 1.25rem;
}

.board-desc-editor :deep(.ProseMirror ol) {
  list-style: decimal;
  padding-left: 1.25rem;
}

.board-desc-editor :deep(.ProseMirror li) {
  margin: 0.2rem 0;
}
</style>
