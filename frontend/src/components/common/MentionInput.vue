<script setup lang="ts">
import { computed, nextTick, ref } from 'vue'
import type { BoardUser } from '@/types/board'

const props = defineProps<{
  modelValue: string
  members: BoardUser[]
}>()

const emit = defineEmits<{ 'update:modelValue': [value: string] }>()

const textareaRef = ref<HTMLTextAreaElement | null>(null)
const open = ref(false)
const query = ref('')
const activeIndex = ref(0)

/** 只列出有昵称的成员；后端按 @昵称 解析提及 */
const candidates = computed(() => {
  const keyword = query.value.trim().toLowerCase()
  return props.members
    .filter((member) => !!member.nickname)
    .filter((member) => {
      if (!keyword) return true
      const nickname = member.nickname as string
      return nickname.toLowerCase().includes(keyword)
    })
    .slice(0, 8)
})

/**
 * 根据光标前文本判断是否处于 @ 输入状态。
 * 仅在行首、空白或常见标点后的 @ 触发，避免把邮箱地址误判为提及。
 */
function detectQuery(value: string, caret: number): void {
  const before = value.slice(0, caret)
  const match = /(?:^|[\s(（，,、])@([^\s@]*)$/.exec(before)
  if (!match) {
    open.value = false
    return
  }
  query.value = match[1] ?? ''
  activeIndex.value = 0
  open.value = candidates.value.length > 0
}

function handleInput(event: Event): void {
  const target = event.target as HTMLTextAreaElement
  emit('update:modelValue', target.value)
  detectQuery(target.value, target.selectionStart ?? target.value.length)
}

/** 选中成员：把光标前的 @query 替换为 @昵称 ，并把光标移动到提及之后 */
async function selectMember(member: BoardUser): Promise<void> {
  const nickname = member.nickname
  const textarea = textareaRef.value
  if (!nickname || !textarea) return

  const value = props.modelValue
  const caret = textarea.selectionStart ?? value.length
  const at = value.slice(0, caret).lastIndexOf('@')
  if (at < 0) return

  const next = `${value.slice(0, at)}@${nickname} ${value.slice(caret)}`
  emit('update:modelValue', next)
  open.value = false
  query.value = ''

  await nextTick()
  const position = at + nickname.length + 2
  textarea.focus()
  textarea.setSelectionRange(position, position)
}

function handleKeydown(event: KeyboardEvent): void {
  if (!open.value) return
  if (event.key === 'ArrowDown') {
    event.preventDefault()
    activeIndex.value = (activeIndex.value + 1) % candidates.value.length
  } else if (event.key === 'ArrowUp') {
    event.preventDefault()
    activeIndex.value =
      (activeIndex.value - 1 + candidates.value.length) % candidates.value.length
  } else if (event.key === 'Enter' || event.key === 'Tab') {
    event.preventDefault()
    const member = candidates.value[activeIndex.value]
    if (member) void selectMember(member)
  } else if (event.key === 'Escape') {
    event.stopPropagation()
    open.value = false
  }
}

function memberInitial(member: BoardUser): string {
  return (member.nickname || '?').charAt(0).toUpperCase()
}
</script>

<template>
  <div class="relative">
    <textarea
      ref="textareaRef"
      :value="modelValue"
      rows="3"
      maxlength="5000"
      placeholder="写下评论，支持 Markdown 与 @ 提及成员"
      class="w-full resize-none rounded-lg border border-[color:var(--color-border)] bg-[color:var(--color-surface)] px-3 py-2 text-sm leading-relaxed text-neutral-900 placeholder:text-neutral-400 focus:border-brand-500 focus:outline-none focus:ring-2 focus:ring-brand-500/15 dark:text-neutral-100"
      @input="handleInput"
      @keydown="handleKeydown"
      @blur="open = false"
    />

    <!-- 成员下拉：置于输入框上方，避免在抽屉底部被裁切 -->
    <transition name="fade">
      <div
        v-if="open"
        class="absolute bottom-full left-0 z-20 mb-1 w-64 max-w-full overflow-hidden rounded-lg border border-[color:var(--color-border)] bg-[color:var(--color-surface-elevated)] py-1 shadow-overlay"
      >
        <button
          v-for="(member, index) in candidates"
          :key="member.id"
          type="button"
          :class="[
            'flex w-full items-center gap-2 px-3 py-1.5 text-left text-sm transition-colors',
            index === activeIndex
              ? 'bg-brand-50 text-brand-700 dark:bg-brand-500/10 dark:text-brand-300'
              : 'text-neutral-700 hover:bg-neutral-100 dark:text-neutral-200 dark:hover:bg-neutral-800',
          ]"
          @mousedown.prevent="selectMember(member)"
        >
          <img
            v-if="member.avatarUrl"
            :src="member.avatarUrl"
            :alt="member.nickname || '成员'"
            class="h-5 w-5 flex-shrink-0 rounded-full object-cover"
          />
          <span
            v-else
            class="flex h-5 w-5 flex-shrink-0 items-center justify-center rounded-full bg-brand-gradient text-[10px] font-semibold text-white"
          >
            {{ memberInitial(member) }}
          </span>
          <span class="truncate">{{ member.nickname }}</span>
        </button>
      </div>
    </transition>
  </div>
</template>
