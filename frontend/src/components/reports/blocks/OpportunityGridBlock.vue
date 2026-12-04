<script setup lang="ts">
import { computed } from 'vue'

interface OpportunityItem {
  title: string
  impact: number
  effort: number
}

interface Quadrant {
  key: string
  title: string
  hint: string
  items: OpportunityItem[]
}

const props = withDefaults(
  defineProps<{
    config: Record<string, unknown>
    data: Record<string, unknown>
    editable: boolean
    /** 公开分享页为 false：数据缺失时显示“暂无数据”，不回退示例 */
    useDemoData?: boolean
  }>(),
  { useDemoData: true },
)

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

function clampLevel(value: unknown): number {
  if (typeof value !== 'number' || !Number.isFinite(value)) return 3
  return Math.min(5, Math.max(0, Math.round(value)))
}

/** 空数据时使用的四条示例机会 */
const FALLBACK_ITEMS: OpportunityItem[] = [
  { title: '一站式数据聚合', impact: 5, effort: 2 },
  { title: 'AI 自动洞察', impact: 4, effort: 3 },
  { title: '报告模板化', impact: 3, effort: 1 },
  { title: '团队协作分享', impact: 3, effort: 4 },
]

/** 标题优先使用 config.title，留空时回退默认文案 */
const heading = computed(() => {
  const value = props.config.title
  return typeof value === 'string' && value.trim() !== '' ? value : '机会矩阵'
})

const items = computed<OpportunityItem[]>(() => {
  const fallback = props.useDemoData ? FALLBACK_ITEMS : []
  const raw = props.data.items
  if (!Array.isArray(raw)) return fallback
  const parsed = raw.filter(isRecord).map((item) => ({
    title: typeof item.title === 'string' && item.title ? item.title : '未命名机会',
    impact: clampLevel(item.impact),
    effort: clampLevel(item.effort),
  }))
  return parsed.length > 0 ? parsed : fallback
})

/** 按影响（纵轴）与成本（横轴）划分四象限 */
const quadrants = computed<Quadrant[]>(() => {
  const groups: Record<string, OpportunityItem[]> = {
    quick: [],
    planned: [],
    fill: [],
    avoid: [],
  }

  items.value.forEach((item) => {
    const highImpact = item.impact >= 3
    const lowEffort = item.effort <= 3
    if (highImpact && lowEffort) groups.quick.push(item)
    else if (highImpact && !lowEffort) groups.planned.push(item)
    else if (!highImpact && lowEffort) groups.fill.push(item)
    else groups.avoid.push(item)
  })

  return [
    { key: 'quick', title: '优先推进', hint: '高影响 · 低成本', items: groups.quick },
    { key: 'planned', title: '重点规划', hint: '高影响 · 高成本', items: groups.planned },
    { key: 'fill', title: '顺手尝试', hint: '低影响 · 低成本', items: groups.fill },
    { key: 'avoid', title: '谨慎评估', hint: '低影响 · 高成本', items: groups.avoid },
  ]
})
</script>

<template>
  <div class="rounded-lg border border-neutral-200 bg-white p-5">
    <div class="flex items-center justify-between gap-3">
      <p class="text-sm font-medium text-neutral-700">{{ heading }}</p>
      <div class="flex gap-3 text-[11px] text-neutral-400">
        <span>纵轴：影响</span>
        <span>横轴：成本</span>
      </div>
    </div>

    <div
      v-if="items.length > 0"
      class="mt-4 grid gap-3 sm:grid-cols-2"
    >
      <div
        v-for="quadrant in quadrants"
        :key="quadrant.key"
        class="rounded-md border border-neutral-200 bg-neutral-50/60 p-3"
      >
        <div class="flex items-baseline justify-between gap-2">
          <p class="text-xs font-semibold text-neutral-700">{{ quadrant.title }}</p>
          <span class="text-[10px] text-neutral-400">{{ quadrant.hint }}</span>
        </div>

        <ul class="mt-2 space-y-1.5">
          <li
            v-for="(item, index) in quadrant.items"
            :key="`${item.title}-${index}`"
            class="rounded border border-neutral-200 bg-white px-2.5 py-2 shadow-sm"
          >
            <p class="text-xs font-medium text-neutral-800">{{ item.title }}</p>
            <p class="mt-1 text-[10px] tabular-nums text-neutral-400">
              影响 {{ item.impact }} · 成本 {{ item.effort }}
            </p>
          </li>
          <li v-if="quadrant.items.length === 0" class="text-[11px] text-neutral-400">暂无</li>
        </ul>
      </div>
    </div>

    <div
      v-else
      class="mt-4 flex min-h-[120px] items-center justify-center rounded-lg border border-dashed border-neutral-200 text-sm text-neutral-400"
    >
      暂无数据
    </div>
  </div>
</template>
