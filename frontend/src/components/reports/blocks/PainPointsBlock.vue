<script setup lang="ts">
import { computed } from 'vue'

interface PainItem {
  title: string
  severity: number
  description: string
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

function clampSeverity(value: number): number {
  if (!Number.isFinite(value)) return 0
  return Math.min(5, Math.max(0, Math.round(value)))
}

/** 空数据时使用的三条示例痛点 */
const FALLBACK_ITEMS: PainItem[] = [
  {
    title: '数据来源分散',
    severity: 4,
    description: '搜索、社交与评测数据分散在多个平台，难以统一对比。',
  },
  {
    title: '分析门槛高',
    severity: 3,
    description: '缺少分析经验时，很难从原始数据中提炼有效结论。',
  },
  {
    title: '报告产出耗时',
    severity: 5,
    description: '从整理数据到排版输出往往需要数小时甚至数天。',
  },
]

/** 标题优先使用 config.title，留空时回退默认文案 */
const heading = computed(() => {
  const value = props.config.title
  return typeof value === 'string' && value.trim() !== '' ? value : '用户痛点'
})

/** config.maxItems 为数字时限制展示条数，范围 1–50 */
const maxItems = computed<number | null>(() => {
  const value = props.config.maxItems
  if (typeof value !== 'number' || !Number.isFinite(value)) return null
  return Math.min(50, Math.max(1, Math.round(value)))
})

const items = computed<PainItem[]>(() => {
  const fallback = props.useDemoData ? FALLBACK_ITEMS : []
  const raw = props.data.items
  if (!Array.isArray(raw)) return fallback
  const parsed = raw.filter(isRecord).map((item) => ({
    title: typeof item.title === 'string' && item.title ? item.title : '未命名痛点',
    severity: typeof item.severity === 'number' ? clampSeverity(item.severity) : 0,
    description: typeof item.description === 'string' ? item.description : '',
  }))
  if (parsed.length === 0) return fallback
  return maxItems.value === null ? parsed : parsed.slice(0, maxItems.value)
})

/** 严重度颜色：越严重越偏红 */
function severityBarClass(severity: number): string {
  if (severity >= 4) return 'bg-red-500'
  if (severity >= 3) return 'bg-amber-500'
  return 'bg-brand-500'
}
</script>

<template>
  <div class="rounded-lg border border-neutral-200 bg-white p-5">
    <p class="text-sm font-medium text-neutral-700">{{ heading }}</p>

    <ul v-if="items.length > 0" class="mt-4 space-y-4">
      <li v-for="(item, index) in items" :key="`${item.title}-${index}`">
        <div class="flex items-center justify-between gap-3">
          <p class="text-sm font-medium text-neutral-900">{{ item.title }}</p>
          <span class="flex-shrink-0 text-xs tabular-nums text-neutral-400">
            严重度 {{ item.severity }}/5
          </span>
        </div>

        <!-- severity 0-5 映射为进度条宽度 -->
        <div class="mt-2 h-1.5 overflow-hidden rounded-full bg-neutral-100">
          <div
            class="h-full rounded-full transition-all duration-700 ease-out"
            :class="severityBarClass(item.severity)"
            :style="{ width: `${(item.severity / 5) * 100}%` }"
          ></div>
        </div>

        <p v-if="item.description" class="mt-2 text-xs leading-relaxed text-neutral-500">
          {{ item.description }}
        </p>
      </li>
    </ul>

    <div
      v-else
      class="mt-4 flex min-h-[120px] items-center justify-center rounded-lg border border-dashed border-neutral-200 text-sm text-neutral-400"
    >
      暂无数据
    </div>
  </div>
</template>
