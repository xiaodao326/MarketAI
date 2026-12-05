<script setup lang="ts">
import { computed } from 'vue'

interface ScoreItem {
  name: string
  value: number
}

const props = withDefaults(
  defineProps<{
    config: Record<string, unknown>
    data: Record<string, unknown>
    editable: boolean
    /** 预览模式下由设置项控制；编辑模式始终显示 */
    showDataSources?: boolean
    /** 公开分享页为 false：数据缺失时显示“暂无数据”，不回退示例 */
    useDemoData?: boolean
  }>(),
  { showDataSources: true, useDemoData: true },
)

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

function clamp(value: number, min: number, max: number): number {
  return Math.min(max, Math.max(min, value))
}

/** 无 breakdown 时使用的稳定示例分项 */
const FALLBACK_BREAKDOWN: ScoreItem[] = [
  { name: '搜索热度', value: 78 },
  { name: '社交声量', value: 69 },
  { name: '用户口碑', value: 85 },
]

const score = computed<number | null>(() => {
  const raw = props.data.score
  if (typeof raw !== 'number' || !Number.isFinite(raw)) {
    return props.useDemoData ? 82 : null
  }
  return clamp(Math.round(raw), 0, 100)
})

/** 配置了数据源 ID 时在标题旁展示 */
const dataSourceId = computed(() => {
  const value = props.config.dataSourceId
  return typeof value === 'string' ? value.trim() : ''
})

const breakdown = computed<ScoreItem[]>(() => {
  const fallback = props.useDemoData ? FALLBACK_BREAKDOWN : []
  const raw = props.data.breakdown
  if (!Array.isArray(raw)) return fallback
  const items = raw.filter(isRecord).map((item) => ({
    name: typeof item.name === 'string' && item.name ? item.name : '分项',
    value:
      typeof item.value === 'number' && Number.isFinite(item.value)
        ? clamp(Math.round(item.value), 0, 100)
        : 0,
  }))
  return items.length > 0 ? items : fallback
})

const RADIUS = 52
const CIRCUMFERENCE = 2 * Math.PI * RADIUS
const dashOffset = computed(() => CIRCUMFERENCE * (1 - (score.value ?? 0) / 100))
</script>

<template>
  <div class="rounded-lg border border-neutral-200 bg-white p-5">
    <div class="flex items-center justify-between gap-3">
      <p class="text-sm font-medium text-neutral-700">综合评分</p>
      <span
        v-if="dataSourceId && showDataSources"
        class="flex-shrink-0 rounded-full bg-brand-50 px-2 py-0.5 text-[10px] text-brand-600 dark:bg-brand-500/10 dark:text-brand-300"
      >
        数据源 #{{ dataSourceId }}
      </span>
    </div>

    <div v-if="score !== null" class="mt-4 flex flex-col items-center gap-6 sm:flex-row">
      <!-- 环形分数 -->
      <div class="relative flex-shrink-0">
        <svg width="132" height="132" viewBox="0 0 132 132">
          <circle
            cx="66"
            cy="66"
            :r="RADIUS"
            fill="none"
            stroke="currentColor"
            class="text-neutral-100"
            stroke-width="10"
          />
          <circle
            cx="66"
            cy="66"
            :r="RADIUS"
            fill="none"
            stroke="#315F92"
            stroke-width="10"
            stroke-linecap="round"
            :stroke-dasharray="CIRCUMFERENCE"
            :stroke-dashoffset="dashOffset"
            transform="rotate(-90 66 66)"
            style="transition: stroke-dashoffset 0.8s cubic-bezier(0.22, 1, 0.36, 1)"
          />
        </svg>
        <div class="absolute inset-0 flex flex-col items-center justify-center">
          <span class="text-3xl font-bold leading-none tabular-nums text-brand-600">{{
            score
          }}</span>
          <span class="mt-1 text-[11px] text-neutral-500">综合得分</span>
        </div>
      </div>

      <!-- 分项进度条 -->
      <div class="w-full flex-1 space-y-3">
        <div v-for="item in breakdown" :key="item.name">
          <div class="mb-1 flex items-baseline justify-between text-sm">
            <span class="text-neutral-600">{{ item.name }}</span>
            <span class="font-semibold tabular-nums text-neutral-900">{{ item.value }}</span>
          </div>
          <div class="h-2 overflow-hidden rounded-full bg-neutral-100">
            <div
              class="h-full rounded-full bg-brand-500 transition-all duration-700 ease-out"
              :style="{ width: `${item.value}%` }"
            ></div>
          </div>
        </div>
      </div>
    </div>

    <div
      v-else
      class="mt-4 flex min-h-[132px] items-center justify-center rounded-lg border border-dashed border-neutral-200 text-sm text-neutral-400"
    >
      暂无数据
    </div>
  </div>
</template>
