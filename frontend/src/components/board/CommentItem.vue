<script setup lang="ts">
import { computed } from 'vue'
import dayjs from 'dayjs'
import { renderMarkdown } from '@/utils/markdown'
import type { BoardComment } from '@/types/board'

const props = defineProps<{ comment: BoardComment }>()

/** Markdown → 净化 → 文本节点高亮；任何一步都不直接信任原始内容 */
const renderedContent = computed(() => {
  const names = (props.comment.mentionedUsers ?? [])
    .map((user) => user.nickname)
    .filter((name): name is string => !!name)
  return renderMarkdown(props.comment.content, names)
})

const authorName = computed(() => props.comment.author?.nickname || '团队成员')
const authorInitial = computed(() => authorName.value.charAt(0).toUpperCase())
const createdText = computed(() => {
  if (!props.comment.createdAt) return ''
  return dayjs(props.comment.createdAt).format('MM-DD HH:mm')
})
</script>

<template>
  <article class="flex gap-2.5">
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
      <div class="flex items-baseline gap-2">
        <span class="text-xs font-medium text-neutral-800 dark:text-neutral-100">{{ authorName }}</span>
        <span v-if="createdText" class="text-[11px] text-neutral-400">{{ createdText }}</span>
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
