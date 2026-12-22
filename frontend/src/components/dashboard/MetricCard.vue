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
  tone?: 'brand' | 'success' | 'warning' | 'accent'
}>()

const tone = computed(() => props.tone || 'brand')

const iconCls = computed(() => {
  const map = {
    brand:   'text-brand-600 dark:text-brand-400 bg-brand-50 dark:bg-brand-500/15',
    success: 'text-emerald-600 dark:text-emerald-400 bg-emerald-50 dark:bg-emerald-500/15',
    warning: 'text-amber-600 dark:text-amber-400 bg-amber-50 dark:bg-amber-500/15',
    accent:  'text-accent-500 dark:text-blue-400 bg-accent-50 dark:bg-blue-500/15',
  }
  return map[tone.value]
})

const trendCls = computed(() => {
  if (props.trend === 'up') {
    return 'text-emerald-700 bg-emerald-50 dark:text-emerald-300 dark:bg-emerald-500/15'
  }
  if (props.trend === 'down') {
    return 'text-red-700 bg-red-50 dark:text-red-300 dark:bg-red-500/15'
  }
  return 'text-neutral-500 bg-neutral-100 dark:text-neutral-400 dark:bg-neutral-800'
})

const TrendIcon = computed(() => {
  if (props.trend === 'up')   return ArrowTrendingUpIcon
  if (props.trend === 'down') return ArrowTrendingDownIcon
  return MinusIcon
})
</script>

<template>
  <div class="rounded-lg bg-[color:var(--color-surface)] border border-[color:var(--color-border)] p-5 transition-colors duration-150 hover:border-brand-500/60">
    <div class="flex items-center justify-between mb-3">
      <span class="text-xs font-medium text-neutral-500 dark:text-neutral-400">{{ label }}</span>
      <div :class="['w-8 h-8 rounded-md flex items-center justify-center', iconCls]">
        <component :is="icon" class="w-4 h-4" />
      </div>
    </div>
    <div class="flex items-end justify-between gap-2">
      <span class="text-[28px] font-bold text-neutral-900 dark:text-white tabular-nums tracking-tight leading-none">
        {{ value }}
      </span>
      <span :class="['inline-flex items-center gap-0.5 px-1.5 py-0.5 text-[11px] font-semibold rounded tabular-nums', trendCls]">
        <component :is="TrendIcon" class="w-3 h-3" />
        {{ Math.abs(delta).toFixed(1) }}%
      </span>
    </div>
  </div>
</template>
