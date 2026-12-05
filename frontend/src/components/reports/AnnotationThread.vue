<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import {
  ArrowLeftIcon,
  ArrowPathIcon,
  CheckIcon,
  ClipboardDocumentListIcon,
  SparklesIcon,
  TrashIcon,
} from '@heroicons/vue/24/outline'
import AppButton from '@/components/ui/AppButton.vue'
import MentionInput from '@/components/common/MentionInput.vue'
import AnnotationCommentItem from '@/components/reports/AnnotationCommentItem.vue'
import { usePermission } from '@/composables/usePermission'
import { useTeamStore } from '@/stores/team'
import { useUserStore } from '@/stores/user'
import { confirm } from '@/utils/feedback'
import { renderMarkdown } from '@/utils/markdown'
import { formatRelativeTime } from '@/utils/relativeTime'
import type { Annotation, AnnotationComment } from '@/types/annotation'
import type { BoardUser } from '@/types/board'

const props = defineProps<{
  annotation: Annotation
  canEdit: boolean
  canComment: boolean
  canApply: boolean
  isMobile: boolean
  /** 预览/只读模式：不可编辑或删除评论 */
  readonly?: boolean
}>()

const emit = defineEmits<{
  close: []
  resolve: []
  reopen: []
  remove: []
  'convert-to-task': []
  'add-comment': [content: string]
  'ai-suggest': []
  'apply-ai': []
  'update-comment': [commentId: number, content: string]
  'delete-comment': [commentId: number]
}>()

const teamStore = useTeamStore()
const userStore = useUserStore()
const { canManageTeam } = usePermission()

const commentDraft = ref('')
const editingId = ref<number | null>(null)
const editDraft = ref('')

// 切换到另一条批注时清空草稿，避免把上一条批注的评论/编辑内容发到新批注
watch(
  () => props.annotation.id,
  () => {
    commentDraft.value = ''
    editingId.value = null
    editDraft.value = ''
  },
)

/** 后端已按 created_at 升序返回，本地新增也追加在末尾；这里再按 id 兜底排序 */
const comments = computed(() =>
  [...(props.annotation.comments ?? [])].sort((left, right) => left.id - right.id),
)

/** 最新一条 AI 评论以建议卡片展示，更早的 AI 评论按普通评论渲染 */
const latestAiComment = computed<AnnotationComment | null>(() => {
  for (let index = comments.value.length - 1; index >= 0; index -= 1) {
    if (comments.value[index]?.aiGenerated) return comments.value[index] as AnnotationComment
  }
  return null
})

/** 提及候选：团队成员转为 MentionInput 需要的 BoardUser 结构 */
const mentionMembers = computed<BoardUser[]>(() =>
  teamStore.members
    .filter((member) => member.status === 'active')
    .map((member) => ({
      id: member.userId,
      nickname: member.nickname,
      avatarUrl: member.avatarUrl,
    })),
)

const authorName = computed(() => props.annotation.author?.nickname || '团队成员')
const authorInitial = computed(() => authorName.value.charAt(0).toUpperCase())
const excerpt = computed(() =>
  (props.annotation.selection?.text ?? '').replace(/\s+/g, ' ').trim(),
)

const quoteClass = computed(() =>
  props.annotation.highlightType === 'info'
    ? 'border-blue-200/70 bg-blue-50/70 dark:border-blue-500/30 dark:bg-blue-500/10'
    : 'border-amber-200/70 bg-amber-50/70 dark:border-amber-500/30 dark:bg-amber-500/10',
)

const statusLabel = computed(() => {
  switch (props.annotation.status) {
    case 'resolved':
      return '已解决'
    case 'converted_to_task':
      return '已转任务'
    default:
      return '待讨论'
  }
})

const statusClass = computed(() => {
  switch (props.annotation.status) {
    case 'resolved':
      return 'bg-emerald-50 text-emerald-600 dark:bg-emerald-500/10 dark:text-emerald-300'
    case 'converted_to_task':
      return 'bg-blue-50 text-blue-600 dark:bg-blue-500/10 dark:text-blue-300'
    default:
      return 'bg-amber-50 text-amber-600 dark:bg-amber-500/10 dark:text-amber-300'
  }
})

const resolvedText = computed(() => {
  const resolvedBy = props.annotation.resolvedBy
  if (!resolvedBy) return ''
  const time = props.annotation.resolvedAt
    ? ` · ${formatRelativeTime(props.annotation.resolvedAt)}`
    : ''
  return `由 ${resolvedBy.nickname || '团队成员'} ${statusLabel.value}${time}`
})

const renderedAiContent = computed(() => {
  if (!latestAiComment.value) return ''
  const names = (latestAiComment.value.mentionedUsers ?? [])
    .map((user) => user.nickname)
    .filter((name): name is string => !!name)
  return renderMarkdown(latestAiComment.value.content, names)
})

function isAiCard(comment: AnnotationComment): boolean {
  return comment.id === latestAiComment.value?.id
}

/** 评论作者或团队 admin 可编辑/删除；移动端与预览模式只读，AI 建议不可修改 */
function canManageComment(comment: AnnotationComment): boolean {
  if (props.isMobile || props.readonly) return false
  if (comment.aiGenerated) return false
  if (canManageTeam.value) return true
  const currentUserId = userStore.userInfo?.userId
  return currentUserId !== undefined && comment.author?.id === currentUserId
}

function submitComment(): void {
  const content = commentDraft.value.trim()
  if (!content || !props.canComment || props.isMobile) return
  emit('add-comment', content)
  commentDraft.value = ''
}

function startEdit(comment: AnnotationComment): void {
  if (props.isMobile || props.readonly) return
  editingId.value = comment.id
  editDraft.value = comment.content
}

function cancelEdit(): void {
  editingId.value = null
  editDraft.value = ''
}

function saveEdit(commentId: number): void {
  // 移动端/预览模式只读：即使编辑态意外残留也不提交
  if (props.isMobile || props.readonly) return
  const content = editDraft.value.trim()
  if (!content) return
  emit('update-comment', commentId, content)
  cancelEdit()
}

async function askDeleteComment(comment: AnnotationComment): Promise<void> {
  // 移动端/预览模式只读，防御性跳过确认与提交
  if (props.isMobile || props.readonly) return
  const ok = await confirm('删除后该评论将无法恢复，确定删除吗？', '删除评论', {
    confirmText: '删除',
    cancelText: '取消',
    danger: true,
  })
  if (ok) emit('delete-comment', comment.id)
}

async function askConvert(): Promise<void> {
  if (props.isMobile) return
  const ok = await confirm('将根据该批注创建一条看板任务，确定继续吗？', '转为看板任务', {
    confirmText: '创建任务',
    cancelText: '取消',
  })
  if (ok) emit('convert-to-task')
}

async function askRemove(): Promise<void> {
  if (props.isMobile) return
  const ok = await confirm('删除后批注及其全部评论将无法恢复，确定删除吗？', '删除批注', {
    confirmText: '删除',
    cancelText: '取消',
    danger: true,
  })
  if (ok) emit('remove')
}

onMounted(async () => {
  try {
    await teamStore.ensureReady()
    const teamId = teamStore.currentTeam?.id
    // 成员列表用于 @ 提及候选；失败时评论仍可正常发送
    if (teamId && teamStore.members.length === 0) {
      await teamStore.fetchMembers(teamId)
    }
  } catch {
    // 忽略：未加载到候选时仍允许直接输入 @昵称
  }
})
</script>

<template>
  <div class="flex h-full min-h-0 flex-col">
    <!-- 顶部：返回、操作、选中文本与状态 -->
    <div class="flex-shrink-0 border-b border-neutral-200 px-4 py-3 dark:border-neutral-800">
      <div class="flex items-center gap-1">
        <button
          type="button"
          class="inline-flex h-7 w-7 items-center justify-center rounded-md text-neutral-500 transition-colors hover:bg-neutral-100 hover:text-neutral-700 dark:text-neutral-400 dark:hover:bg-neutral-800 dark:hover:text-neutral-200"
          title="返回批注列表"
          aria-label="返回批注列表"
          @click="emit('close')"
        >
          <ArrowLeftIcon class="h-4 w-4" />
        </button>
        <span class="text-sm font-semibold text-neutral-900 dark:text-neutral-100">批注详情</span>

        <div class="ml-auto flex items-center gap-0.5">
          <button
            v-if="canEdit && !isMobile && !latestAiComment"
            type="button"
            class="inline-flex h-7 w-7 items-center justify-center rounded-md text-brand-500 transition-colors hover:bg-brand-50 dark:text-brand-400 dark:hover:bg-brand-500/10"
            title="生成 AI 建议"
            aria-label="生成 AI 建议"
            @click="emit('ai-suggest')"
          >
            <SparklesIcon class="h-4 w-4" />
          </button>
          <button
            v-if="canEdit && !isMobile && annotation.status === 'open'"
            type="button"
            class="inline-flex h-7 w-7 items-center justify-center rounded-md text-neutral-500 transition-colors hover:bg-emerald-50 hover:text-emerald-600 dark:text-neutral-400 dark:hover:bg-emerald-500/10"
            title="标记已解决"
            aria-label="标记已解决"
            @click="emit('resolve')"
          >
            <CheckIcon class="h-4 w-4" />
          </button>
          <button
            v-if="canEdit && !isMobile && annotation.status !== 'open'"
            type="button"
            class="inline-flex h-7 w-7 items-center justify-center rounded-md text-neutral-500 transition-colors hover:bg-neutral-100 hover:text-neutral-700 dark:text-neutral-400 dark:hover:bg-neutral-800 dark:hover:text-neutral-200"
            title="重新打开"
            aria-label="重新打开"
            @click="emit('reopen')"
          >
            <ArrowPathIcon class="h-4 w-4" />
          </button>
          <button
            v-if="canEdit && !isMobile && annotation.status !== 'converted_to_task'"
            type="button"
            class="inline-flex h-7 w-7 items-center justify-center rounded-md text-neutral-500 transition-colors hover:bg-neutral-100 hover:text-neutral-700 dark:text-neutral-400 dark:hover:bg-neutral-800 dark:hover:text-neutral-200"
            title="转为看板任务"
            aria-label="转为看板任务"
            @click="askConvert"
          >
            <ClipboardDocumentListIcon class="h-4 w-4" />
          </button>
          <button
            v-if="canEdit && !isMobile"
            type="button"
            class="inline-flex h-7 w-7 items-center justify-center rounded-md text-neutral-400 transition-colors hover:bg-red-50 hover:text-red-500 dark:hover:bg-red-500/10"
            title="删除批注"
            aria-label="删除批注"
            @click="askRemove"
          >
            <TrashIcon class="h-4 w-4" />
          </button>
        </div>
      </div>

      <p
        :class="['mt-3 line-clamp-3 rounded-lg border px-3 py-2 text-xs leading-relaxed text-neutral-700 dark:text-neutral-200', quoteClass]"
        :title="annotation.selection?.text"
      >
        {{ excerpt || '（无选中文本）' }}
      </p>

      <div class="mt-2 flex items-center gap-2 text-[11px] text-neutral-400">
        <img
          v-if="annotation.author?.avatarUrl"
          :src="annotation.author.avatarUrl"
          :alt="authorName"
          class="h-5 w-5 rounded-full object-cover"
        />
        <span
          v-else
          class="flex h-5 w-5 items-center justify-center rounded-full bg-brand-gradient text-[10px] font-semibold text-white"
        >
          {{ authorInitial }}
        </span>
        <span class="text-neutral-500 dark:text-neutral-400">{{ authorName }}</span>
        <span>{{ formatRelativeTime(annotation.createdAt) }}</span>
        <span :class="['ml-auto rounded px-1.5 py-0.5 font-medium', statusClass]">
          {{ statusLabel }}
        </span>
      </div>

      <p v-if="resolvedText" class="mt-1 text-[11px] text-neutral-400">{{ resolvedText }}</p>
    </div>

    <!-- 评论时间线：最早在上 -->
    <div class="min-h-0 flex-1 overflow-y-auto px-4 py-3">
      <p
        v-if="comments.length === 0"
        class="py-10 text-center text-xs leading-relaxed text-neutral-400"
      >
        还没有评论，发表你的看法吧。
      </p>

      <div v-for="comment in comments" :key="comment.id" class="mb-4 last:mb-0">
        <!-- 编辑态：原地替换为输入框 -->
        <div
          v-if="editingId === comment.id && !isMobile && !readonly"
          class="rounded-lg border border-brand-300 bg-white p-2 dark:border-brand-500/40 dark:bg-neutral-800"
        >
          <MentionInput v-model="editDraft" :members="mentionMembers" />
          <div class="mt-2 flex justify-end gap-2">
            <AppButton size="sm" variant="secondary" @click="cancelEdit">取消</AppButton>
            <AppButton size="sm" :disabled="!editDraft.trim()" @click="saveEdit(comment.id)">
              保存
            </AppButton>
          </div>
        </div>

        <!-- AI 建议卡片：蓝色左边框 + sparkle -->
        <div
          v-else-if="isAiCard(comment)"
          class="rounded-lg border border-blue-200 border-l-4 border-l-blue-500 bg-blue-50/60 p-3 dark:border-blue-500/30 dark:bg-blue-500/10"
        >
          <div class="flex items-center gap-1.5 text-xs font-medium text-blue-700 dark:text-blue-300">
            <SparklesIcon class="h-4 w-4" />
            AI 建议
            <span class="font-normal text-neutral-400">
              {{ formatRelativeTime(comment.createdAt) }}
            </span>
          </div>
          <div
            class="comment-markdown mt-2 break-words text-sm leading-relaxed text-neutral-700 dark:text-neutral-200"
            v-html="renderedAiContent"
          />
          <div v-if="canEdit && !isMobile" class="mt-2 flex items-center justify-end gap-2">
            <!-- 已解决/已转任务的批注缓存已清除，不能再应用或重新生成建议 -->
            <template v-if="annotation.status === 'open'">
              <AppButton v-if="canApply" size="sm" @click="emit('apply-ai')">
                应用修改
              </AppButton>
              <AppButton size="sm" variant="secondary" @click="emit('ai-suggest')">
                调整措辞
              </AppButton>
            </template>
            <span v-else class="text-[11px] text-neutral-400">批注已处理</span>
          </div>
        </div>

        <AnnotationCommentItem
          v-else
          :comment="comment"
          :can-manage="canManageComment(comment)"
          @edit="startEdit"
          @delete="askDeleteComment"
        />
      </div>
    </div>

    <!-- 底部评论输入 -->
    <div class="flex-shrink-0 border-t border-neutral-200 px-4 py-3 dark:border-neutral-800">
      <template v-if="canComment && !isMobile">
        <MentionInput v-model="commentDraft" :members="mentionMembers" />
        <div class="mt-2 flex items-center justify-between">
          <span class="text-[11px] text-neutral-400">支持 Markdown 与 @ 提及成员</span>
          <AppButton size="sm" :disabled="!commentDraft.trim()" @click="submitComment">
            发表评论
          </AppButton>
        </div>
      </template>
      <p v-else class="text-xs text-neutral-400">
        {{ isMobile ? '移动端仅可查看批注，请在桌面端参与讨论。' : '你当前没有评论权限。' }}
      </p>
    </div>
  </div>
</template>

<style scoped>
.comment-markdown :deep(p) {
  margin: 0.25rem 0;
}

.comment-markdown :deep(p:first-child) {
  margin-top: 0;
}

.comment-markdown :deep(p:last-child) {
  margin-bottom: 0;
}

.comment-markdown :deep(a) {
  color: #294F7A;
  text-decoration: underline;
}

.comment-markdown :deep(code) {
  border-radius: 0.25rem;
  background: rgba(0, 0, 0, 0.06);
  padding: 0.1rem 0.25rem;
  font-size: 0.85em;
}

.comment-markdown :deep(pre) {
  overflow-x: auto;
  border-radius: 0.5rem;
  background: rgba(0, 0, 0, 0.06);
  padding: 0.5rem 0.75rem;
}

.comment-markdown :deep(ul),
.comment-markdown :deep(ol) {
  padding-left: 1.25rem;
}

.comment-markdown :deep(ul) {
  list-style: disc;
}

.comment-markdown :deep(ol) {
  list-style: decimal;
}

.comment-markdown :deep(blockquote) {
  border-left: 3px solid rgba(79, 70, 229, 0.4);
  padding-left: 0.75rem;
  color: #6b7280;
}
</style>
