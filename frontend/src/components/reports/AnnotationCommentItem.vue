<script setup lang="ts">
import { computed } from 'vue'
import { PencilIcon, TrashIcon } from '@heroicons/vue/24/outline'
import { renderMarkdown } from '@/utils/markdown'
import { formatRelativeTime } from '@/utils/relativeTime'
import type { AnnotationComment } from '@/types/annotation'

const props = defineProps<{
  comment: AnnotationComment
  canManage: boolean
}>()

const emit = defineEmits<{
  edit: [comment: AnnotationComment]
  delete: [comment: AnnotationComment]
}>()

const authorName = computed(() => props.comment.author?.nickname || '团队成员')
const authorInitial = computed(() => authorName.value.charAt(0).toUpperCase())

/** Markdown → 净化 → 文本节点高亮；不直接信任原始内容 */
const renderedContent = computed(() => {
  const names = (props.comment.mentionedUsers ?? [])
    .map((user) => user.nickname)
    .filter((name): name is string => !!name)
  return renderMarkdown(props.comment.content, names)
})

const timeText = computed(() => formatRelativeTime(props.comment.createdAt))
const edited = computed(
  () => !!props.comment.updatedAt && props.comment.updatedAt !== props.comment.createdAt,
)
</script>

<template>
  <article class="group flex gap-2.5">
    <img
      v-if="comment.author?.avatarUrl"
      :src="comment.author.avatarUrl"
      :alt="authorName"
      class="mt-0.5 h-7 w-7 flex-shrink-0 rounded-full object-cover"
    />
    <span
      v-else
      class="mt-0.5 flex h-7 w-7 flex-shrink-0 items-center justify-center rounded-full bg-brand-gradient text-[11px] font-semibold text-white"
    >
      {{ authorInitial }}
    </span>

    <div class="min-w-0 flex-1">
      <div class="flex items-center gap-2">
        <span class="text-xs font-medium text-neutral-800 dark:text-neutral-100">
          {{ authorName }}
        </span>
        <span
          v-if="comment.aiGenerated"
          class="rounded bg-blue-50 px-1 py-0.5 text-[10px] font-medium text-blue-600 dark:bg-blue-500/10 dark:text-blue-300"
        >
          AI
        </span>
        <span v-if="timeText" class="text-[11px] text-neutral-400">{{ timeText }}</span>
        <span v-if="edited" class="text-[11px] text-neutral-400">已编辑</span>

        <div
          v-if="canManage"
          class="ml-auto flex items-center gap-0.5 opacity-0 transition-opacity focus-within:opacity-100 group-hover:opacity-100"
        >
          <button
            type="button"
            class="inline-flex h-6 w-6 items-center justify-center rounded text-neutral-400 transition-colors hover:bg-neutral-100 hover:text-neutral-700 dark:hover:bg-neutral-800 dark:hover:text-neutral-200"
            title="编辑评论"
            aria-label="编辑评论"
            @click="emit('edit', comment)"
          >
            <PencilIcon class="h-3.5 w-3.5" />
          </button>
          <button
            type="button"
            class="inline-flex h-6 w-6 items-center justify-center rounded text-neutral-400 transition-colors hover:bg-red-50 hover:text-red-500 dark:hover:bg-red-500/10"
            title="删除评论"
            aria-label="删除评论"
            @click="emit('delete', comment)"
          >
            <TrashIcon class="h-3.5 w-3.5" />
          </button>
        </div>
      </div>

      <!-- 内容已经 marked 解析与 DOMPurify 净化，@ 高亮在净化后的文本节点上完成 -->
      <div
        class="comment-markdown mt-1 break-words text-sm leading-relaxed text-neutral-700 dark:text-neutral-300"
        v-html="renderedContent"
      />
    </div>
  </article>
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
