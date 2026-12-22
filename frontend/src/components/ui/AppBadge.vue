<script setup lang="ts">
import { computed } from 'vue'

type Tone = 'brand' | 'success' | 'warning' | 'danger' | 'neutral' | 'info' | 'accent'

interface Props {
  tone?: Tone
  dot?: boolean
  outline?: boolean
  size?: 'sm' | 'md'
}

const props = withDefaults(defineProps<Props>(), {
  tone: 'neutral',
  dot: false,
  outline: false,
  size: 'sm',
})

const toneCls = computed(() => {
  const filled: Record<Tone, string> = {
    brand:   'bg-brand-50 text-brand-700 ring-1 ring-inset ring-brand-500/25 dark:bg-brand-500/15 dark:text-brand-300 dark:ring-brand-500/30',
    success: 'bg-emerald-50 text-emerald-700 ring-1 ring-inset ring-emerald-600/20 dark:bg-emerald-500/15 dark:text-emerald-300 dark:ring-emerald-400/25',
    warning: 'bg-amber-50 text-amber-800 ring-1 ring-inset ring-amber-600/20 dark:bg-amber-500/15 dark:text-amber-300 dark:ring-amber-400/25',
    danger:  'bg-red-50 text-red-700 ring-1 ring-inset ring-red-600/20 dark:bg-red-500/15 dark:text-red-300 dark:ring-red-400/25',
    info:    'bg-accent-50 text-accent-600 ring-1 ring-inset ring-accent-500/20 dark:bg-blue-500/15 dark:text-blue-300 dark:ring-blue-400/25',
    accent:  'bg-accent-50 text-accent-600 ring-1 ring-inset ring-accent-500/20 dark:bg-blue-500/15 dark:text-blue-300 dark:ring-blue-400/25',
    neutral: 'bg-neutral-100 text-neutral-700 ring-1 ring-inset ring-neutral-500/15 dark:bg-neutral-800 dark:text-neutral-300 dark:ring-neutral-700',
  }
  const outlined: Record<Tone, string> = {
    brand:   'ring-1 ring-inset ring-brand-300 dark:ring-brand-500/40 text-brand-700 dark:text-brand-300 bg-transparent',
    success: 'ring-1 ring-inset ring-emerald-300 dark:ring-emerald-500/40 text-emerald-700 dark:text-emerald-300 bg-transparent',
    warning: 'ring-1 ring-inset ring-amber-300 dark:ring-amber-500/40 text-amber-800 dark:text-amber-300 bg-transparent',
    danger:  'ring-1 ring-inset ring-red-300 dark:ring-red-500/40 text-red-700 dark:text-red-300 bg-transparent',
    info:    'ring-1 ring-inset ring-accent-200 dark:ring-blue-500/40 text-accent-600 dark:text-blue-300 bg-transparent',
    accent:  'ring-1 ring-inset ring-accent-200 dark:ring-blue-500/40 text-accent-600 dark:text-blue-300 bg-transparent',
    neutral: 'ring-1 ring-inset ring-neutral-300 dark:ring-neutral-700 text-neutral-600 dark:text-neutral-300 bg-transparent',
  }
  return props.outline ? outlined[props.tone] : filled[props.tone]
})

const dotCls = computed<Record<Tone, string>>(() => ({
  brand: 'bg-brand-500',
  success: 'bg-emerald-500',
  warning: 'bg-amber-500',
  danger: 'bg-red-500',
  info: 'bg-accent-500 dark:bg-blue-400',
  accent: 'bg-accent-500 dark:bg-blue-400',
  neutral: 'bg-neutral-400',
}))
</script>

<template>
  <span
    :class="[
      'inline-flex items-center gap-1.5 rounded font-medium whitespace-nowrap',
      size === 'sm' ? 'px-2 py-0.5 text-[11px]' : 'px-2.5 py-1 text-xs',
      toneCls,
    ]"
  >
    <span
      v-if="dot"
      class="inline-block w-1.5 h-1.5 rounded-full flex-shrink-0"
      :class="dotCls[tone]"
    />
    <slot />
  </span>
</template>
