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

const toneCls = computed(() => {
  const map = {
    brand: {
      glow: 'from-brand-500/15 via-brand-500/5 to-transparent',
      iconBox: 'bg-brand-50 text-brand-600 ring-brand-500/15 dark:bg-brand-500/15 dark:text-brand-300 dark:ring-brand-400/25',
    },
    success: {
      glow: 'from-emerald-500/15 via-emerald-500/5 to-transparent',
      iconBox: 'bg-emerald-50 text-emerald-600 ring-emerald-500/15 dark:bg-emerald-500/15 dark:text-emerald-300 dark:ring-emerald-400/25',
    },
    warning: {
      glow: 'from-amber-500/15 via-amber-500/5 to-transparent',
      iconBox: 'bg-amber-50 text-amber-600 ring-amber-500/15 dark:bg-amber-500/15 dark:text-amber-300 dark:ring-amber-400/25',
    },
    accent: {
      glow: 'from-accent-500/15 via-accent-500/5 to-transparent',
      iconBox: 'bg-accent-50 text-accent-600 ring-accent-500/15 dark:bg-accent-500/15 dark:text-accent-300 dark:ring-accent-400/25',
    },
  }
  return map[tone.value]
})

const trendCls = computed(() => {
  if (props.trend === 'up') {
    return 'text-emerald-700 bg-emerald-50 ring-1 ring-inset ring-emerald-600/20 dark:text-emerald-300 dark:bg-emerald-500/15 dark:ring-emerald-400/25'
  }
  if (props.trend === 'down') {
    return 'text-red-700 bg-red-50 ring-1 ring-inset ring-red-600/20 dark:text-red-300 dark:bg-red-500/15 dark:ring-red-400/25'
  }
  return 'text-neutral-500 bg-neutral-100 ring-1 ring-inset ring-neutral-500/15 dark:text-neutral-400 dark:bg-white/5 dark:ring-white/10'
})

const TrendIcon = computed(() => {
  if (props.trend === 'up')   return ArrowTrendingUpIcon
  if (props.trend === 'down') return ArrowTrendingDownIcon
  return MinusIcon
})
</script>

<template>
  <div class="relative rounded-xl bg-[color:var(--color-surface)] border border-[color:var(--color-border)] shadow-card dark:shadow-[inset_0_1px_0_rgba(255,255,255,0.04)] p-5 overflow-hidden transition-all duration-200 hover:shadow-card-hover hover:border-brand-300/70 dark:hover:border-brand-400/35">
    <!-- 柔和径向氛围光 -->
    <div :class="['absolute -top-10 -right-10 w-36 h-36 rounded-full bg-gradient-to-bl pointer-events-none', toneCls.glow]" />

    <div class="relative">
      <div class="flex items-center justify-between mb-3.5">
        <span class="text-xs font-medium text-neutral-500 dark:text-neutral-400 tracking-wide">{{ label }}</span>
        <div :class="['w-9 h-9 rounded-xl ring-1 ring-inset flex items-center justify-center', toneCls.iconBox]">
          <component :is="icon" class="w-[18px] h-[18px]" />
        </div>
      </div>
      <div class="flex items-end justify-between gap-2">
        <span class="text-[28px] font-bold text-neutral-900 dark:text-neutral-50 tabular-nums tracking-tight leading-none">
          {{ value }}
        </span>
        <span :class="['inline-flex items-center gap-0.5 px-2 py-0.5 text-[11px] font-semibold rounded-full tabular-nums', trendCls]">
          <component :is="TrendIcon" class="w-3 h-3" />
          {{ Math.abs(delta).toFixed(1) }}%
        </span>
      </div>
    </div>
  </div>
</template>
