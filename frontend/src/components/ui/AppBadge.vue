<script setup lang="ts">
import { computed } from 'vue'

type Tone = 'brand' | 'success' | 'warning' | 'danger' | 'neutral' | 'info' | 'accent'

interface Props {
  tone?: Tone
  /** 点状指示 */
  dot?: boolean
  /** 边框变体 */
  outline?: boolean
  size?: 'sm' | 'md'
}

const props = withDefaults(defineProps<Props>(), {
  tone: 'neutral',
  dot: false,
  outline: false,
  size: 'sm',
})

// 使用 Tailwind v3 标准透明度（/15、/20、/25），确保暗色模式柔和通透不刺眼
const toneCls = computed(() => {
  const filled: Record<Tone, string> = {
    brand:   'bg-brand-50 text-brand-700 ring-1 ring-inset ring-brand-500/20 dark:bg-brand-500/15 dark:text-brand-300 dark:ring-brand-400/25',
    success: 'bg-emerald-50 text-emerald-700 ring-1 ring-inset ring-emerald-600/20 dark:bg-emerald-500/15 dark:text-emerald-300 dark:ring-emerald-400/25',
    warning: 'bg-amber-50 text-amber-700 ring-1 ring-inset ring-amber-600/20 dark:bg-amber-500/15 dark:text-amber-300 dark:ring-amber-400/25',
    danger:  'bg-red-50 text-red-700 ring-1 ring-inset ring-red-600/20 dark:bg-red-500/15 dark:text-red-300 dark:ring-red-400/25',
    info:    'bg-sky-50 text-sky-700 ring-1 ring-inset ring-sky-600/20 dark:bg-sky-500/15 dark:text-sky-300 dark:ring-sky-400/25',
    accent:  'bg-accent-50 text-accent-700 ring-1 ring-inset ring-accent-600/20 dark:bg-accent-500/15 dark:text-accent-300 dark:ring-accent-400/25',
    neutral: 'bg-neutral-100 text-neutral-600 ring-1 ring-inset ring-neutral-500/15 dark:bg-white/5 dark:text-neutral-300 dark:ring-white/10',
  }
  const outlined: Record<Tone, string> = {
    brand:   'ring-1 ring-inset ring-brand-300/80 dark:ring-brand-400/35 text-brand-700 dark:text-brand-300 bg-brand-50/40 dark:bg-brand-500/10',
    success: 'ring-1 ring-inset ring-emerald-300/80 dark:ring-emerald-400/35 text-emerald-700 dark:text-emerald-300 bg-emerald-50/40 dark:bg-emerald-500/10',
    warning: 'ring-1 ring-inset ring-amber-300/80 dark:ring-amber-400/35 text-amber-700 dark:text-amber-300 bg-amber-50/40 dark:bg-amber-500/10',
    danger:  'ring-1 ring-inset ring-red-300/80 dark:ring-red-400/35 text-red-700 dark:text-red-300 bg-red-50/40 dark:bg-red-500/10',
    info:    'ring-1 ring-inset ring-sky-300/80 dark:ring-sky-400/35 text-sky-700 dark:text-sky-300 bg-sky-50/40 dark:bg-sky-500/10',
    accent:  'ring-1 ring-inset ring-accent-300/80 dark:ring-accent-400/35 text-accent-700 dark:text-accent-300 bg-accent-50/40 dark:bg-accent-500/10',
    neutral: 'ring-1 ring-inset ring-neutral-300/80 dark:ring-white/15 text-neutral-600 dark:text-neutral-300 bg-transparent',
  }
  return props.outline ? outlined[props.tone] : filled[props.tone]
})

const dotCls = computed<Record<Tone, string>>(() => ({
  brand: 'bg-brand-500 dark:bg-brand-400',
  success: 'bg-emerald-500 dark:bg-emerald-400',
  warning: 'bg-amber-500 dark:bg-amber-400',
  danger: 'bg-red-500 dark:bg-red-400',
  info: 'bg-sky-500 dark:bg-sky-400',
  accent: 'bg-accent-500 dark:bg-accent-400',
  neutral: 'bg-neutral-400',
}))
</script>

<template>
  <span
    :class="[
      'inline-flex items-center gap-1.5 rounded-full font-medium whitespace-nowrap',
      size === 'sm' ? 'px-2.5 py-0.5 text-[11px]' : 'px-3 py-1 text-xs',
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
