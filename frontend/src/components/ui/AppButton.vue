<script setup lang="ts">
import { computed } from 'vue'

interface Props {
  variant?: 'primary' | 'secondary' | 'ghost' | 'danger' | 'gradient'
  size?: 'sm' | 'md' | 'lg'
  loading?: boolean
  disabled?: boolean
  block?: boolean
  type?: 'button' | 'submit' | 'reset'
}

const props = withDefaults(defineProps<Props>(), {
  variant: 'primary',
  size: 'md',
  loading: false,
  disabled: false,
  block: false,
  type: 'button',
})

const sizeCls = computed(() => {
  switch (props.size) {
    case 'sm': return 'h-8 px-3 text-xs'
    case 'lg': return 'h-10 px-5 text-sm'
    default:   return 'h-9 px-4 text-sm'
  }
})

// Cloudflare 官网风格按钮：实心标志橙主按钮 + 利落黑白描边次按钮，零多余光晕
const variantCls = computed(() => {
  switch (props.variant) {
    case 'primary':
    case 'gradient':
      return 'bg-brand-500 text-white hover:bg-brand-600 active:bg-brand-700'
    case 'secondary':
      return 'bg-[color:var(--color-surface)] border border-[color:var(--color-border-strong)] text-neutral-900 dark:text-neutral-100 hover:bg-[color:var(--color-surface-muted)] hover:border-neutral-400 dark:hover:border-neutral-500'
    case 'ghost':
      return 'text-neutral-600 dark:text-neutral-300 hover:bg-[color:var(--color-surface-muted)] hover:text-neutral-900 dark:hover:text-white'
    case 'danger':
      return 'bg-red-600 text-white hover:bg-red-700 active:bg-red-800'
  }
})
</script>

<template>
  <button
    :type="type"
    :disabled="disabled || loading"
    :class="[
      'inline-flex items-center justify-center gap-1.5 rounded-md font-medium select-none',
      'focus-visible:ring-2 focus-visible:ring-brand-500 focus-visible:ring-offset-2 focus-visible:ring-offset-[color:var(--color-surface)]',
      'transition-colors duration-150',
      'disabled:opacity-50 disabled:cursor-not-allowed',
      block && 'w-full',
      sizeCls,
      variantCls,
    ]"
  >
    <svg
      v-if="loading"
      class="w-3.5 h-3.5 animate-spin"
      viewBox="0 0 24 24"
      fill="none"
    >
      <circle cx="12" cy="12" r="10" stroke="currentColor" stroke-width="3" class="opacity-25" />
      <path
        d="M4 12a8 8 0 018-8"
        stroke="currentColor"
        stroke-width="3"
        stroke-linecap="round"
      />
    </svg>
    <slot />
  </button>
</template>
