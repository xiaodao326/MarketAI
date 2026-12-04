<script setup lang="ts">
import { computed } from 'vue'

interface PersonaItem {
  name: string
  role: string
  age?: number
  tags: string[]
  quote: string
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

/** 空数据时使用的两张示例画像 */
const FALLBACK_PERSONAS: PersonaItem[] = [
  {
    name: '林晓',
    role: '产品经理',
    age: 29,
    tags: ['效率工具', '数据驱动'],
    quote: '我需要更快地判断市场趋势，减少拍脑袋决策。',
  },
  {
    name: '陈默',
    role: '独立开发者',
    age: 33,
    tags: ['低成本验证', '快速上线'],
    quote: '希望用公开数据先验证产品方向，再投入开发。',
  },
]

/** 标题优先使用 config.title，留空时回退默认文案 */
const heading = computed(() => {
  const value = props.config.title
  return typeof value === 'string' && value.trim() !== '' ? value : '用户画像'
})

const personas = computed<PersonaItem[]>(() => {
  const fallback = props.useDemoData ? FALLBACK_PERSONAS : []
  const raw = props.data.personas
  if (!Array.isArray(raw)) return fallback
  const items = raw.filter(isRecord).map((item) => ({
    name: typeof item.name === 'string' && item.name ? item.name : '未命名用户',
    role: typeof item.role === 'string' ? item.role : '',
    age: typeof item.age === 'number' && Number.isFinite(item.age) ? item.age : undefined,
    tags: Array.isArray(item.tags)
      ? item.tags.filter((tag): tag is string => typeof tag === 'string' && tag.length > 0)
      : [],
    quote: typeof item.quote === 'string' ? item.quote : '',
  }))
  return items.length > 0 ? items : fallback
})
</script>

<template>
  <div class="rounded-lg border border-neutral-200 bg-white p-5">
    <p class="text-sm font-medium text-neutral-700">{{ heading }}</p>

    <div
      v-if="personas.length > 0"
      class="mt-4 grid gap-4 sm:grid-cols-2"
    >
      <div
        v-for="(persona, index) in personas"
        :key="`${persona.name}-${index}`"
        class="rounded-lg border border-neutral-200 bg-neutral-50/60 p-4"
      >
        <div class="flex items-center gap-3">
          <div
            class="flex h-10 w-10 flex-shrink-0 items-center justify-center rounded-full bg-brand-100 text-sm font-semibold text-brand-700"
          >
            {{ persona.name.slice(0, 1) }}
          </div>
          <div class="min-w-0">
            <p class="truncate text-sm font-semibold text-neutral-900">{{ persona.name }}</p>
            <p class="truncate text-xs text-neutral-500">
              {{ persona.role }}<span v-if="persona.age"> · {{ persona.age }} 岁</span>
            </p>
          </div>
        </div>

        <div v-if="persona.tags.length > 0" class="mt-3 flex flex-wrap gap-1.5">
          <span
            v-for="tag in persona.tags"
            :key="tag"
            class="rounded-full bg-white px-2 py-0.5 text-[10px] text-neutral-600 ring-1 ring-neutral-200"
          >
            {{ tag }}
          </span>
        </div>

        <p
          v-if="persona.quote"
          class="mt-3 border-l-2 border-brand-300 pl-3 text-xs italic leading-relaxed text-neutral-500"
        >
          “{{ persona.quote }}”
        </p>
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
