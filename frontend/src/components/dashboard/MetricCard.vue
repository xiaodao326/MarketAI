<script setup lang="ts">
import { computed } from 'vue'
import type { Component } from 'vue'
import { ArrowTrendingUpIcon, ArrowTrendingDownIcon, MinusIcon } from '@heroicons/vue/24/outline'

const props = defineProps<{
  icon: Component
  label: string
  value: string | number
  delta: number
  trend: 'up' | 'down' | 'stable'
  /** 主题色调, 默认 brand */
  tone?: 'brand' | 'success' | 'warning' | 'accent'
}>()

const tone = computed(() => props.tone || 'brand')

const toneCls = computed(() => {
  const map = {
    brand:   { bg: 'bg-brand-50 dark:bg-brand-500/15',     icon: 'text-brand-600 dark:text-brand-400' },
    success: { bg: 'bg-emerald-50 dark:bg-emerald-500/15', icon: 'text-emerald-600 dark:text-emerald-400' },
    warning: { bg: 'bg-amber-50 dark:bg-amber-500/15',     icon: 'text-amber-600 dark:text-amber-400' },
    accent:  { bg: 'bg-sky-50 dark:bg-sky-500/15',         icon: 'text-sky-600 dark:text-sky-400' },
  }
  return map[tone.value]
})

const trendCls = computed(() => {
  if (props.trend === 'up')   return 'text-emerald-600 dark:text-emerald-400 bg-emerald-50 dark:bg-emerald-500/15'
  if (props.trend === 'down') return 'text-red-600 dark:text-red-400 bg-red-50 dark:bg-red-500/15'
  return 'text-neutral-500 dark:text-neutral-400 bg-neutral-100 dark:bg-neutral-800'
})

const TrendIcon = computed(() => {
  if (props.trend === 'up')   return ArrowTrendingUpIcon
  if (props.trend === 'down') return ArrowTrendingDownIcon
  return MinusIcon
})
</script>

<template>
  <div class="rounded-xl bg-[color:var(--color-surface)] border border-[color:var(--color-border)] shadow-card p-5 transition-all duration-200 hover:shadow-card-hover hover:border-[color:var(--color-border-strong)]">
    <div class="flex items-center justify-between mb-4">
      <span class="text-xs font-medium text-neutral-500 dark:text-neutral-400">{{ label }}</span>
      <div :class="['w-8 h-8 rounded-lg flex items-center justify-center', toneCls.bg]">
        <component :is="icon" :class="['w-4 h-4', toneCls.icon]" />
      </div>
    </div>
    <div class="flex items-end justify-between gap-2">
      <span class="text-[28px] font-bold text-neutral-900 dark:text-neutral-100 tabular-nums leading-none">{{ value }}</span>
      <span :class="['inline-flex items-center gap-0.5 px-1.5 py-0.5 text-[11px] font-semibold rounded-md tabular-nums', trendCls]">
        <component :is="TrendIcon" class="w-3 h-3" />
        {{ Math.abs(delta).toFixed(1) }}%
      </span>
    </div>
  </div>
</template>
