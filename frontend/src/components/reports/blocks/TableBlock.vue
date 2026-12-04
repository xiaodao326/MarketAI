<script setup lang="ts">
import { computed } from 'vue'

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

function readStringArray(value: unknown): string[] {
  if (!Array.isArray(value)) return []
  return value.filter((item): item is string => typeof item === 'string' && item.length > 0)
}

const rows = computed<Array<Record<string, string | number>>>(() => {
  const raw = props.data.rows
  if (!Array.isArray(raw)) return []
  return raw.filter(isRecord).map((row) => {
    const normalized: Record<string, string | number> = {}
    Object.entries(row).forEach(([key, value]) => {
      if (typeof value === 'string' || typeof value === 'number') normalized[key] = value
    })
    return normalized
  })
})

/** 列优先取 config.columns，其次取首行 keys */
const columns = computed<string[]>(() => {
  const configured = readStringArray(props.config.columns)
  if (configured.length > 0) return configured
  const firstRow = rows.value[0]
  return firstRow ? Object.keys(firstRow) : ['指标', '数值', '变化']
})

/** 空数据时：编辑/预览渲染两行稳定示例，公开分享页保持为空 */
const displayRows = computed<Array<Record<string, string | number>>>(() => {
  if (rows.value.length > 0) return rows.value
  if (!props.useDemoData) return []
  return [1, 2].map((index) => {
    const row: Record<string, string | number> = {}
    columns.value.forEach((column, columnIndex) => {
      row[column] = columnIndex === 0 ? `示例指标 ${index}` : '—'
    })
    return row
  })
})
</script>

<template>
  <div class="rounded-lg border border-neutral-200 bg-white p-5">
    <p class="text-sm font-medium text-neutral-700">数据表格</p>

    <div class="mt-3 overflow-x-auto">
      <table class="w-full border-collapse text-sm">
        <thead>
          <tr class="bg-neutral-50">
            <th
              v-for="column in columns"
              :key="column"
              class="whitespace-nowrap border-b border-neutral-200 px-3 py-2 text-left text-xs font-semibold text-neutral-600"
            >
              {{ column }}
            </th>
          </tr>
        </thead>
        <tbody>
          <tr v-if="displayRows.length === 0">
            <td
              :colspan="columns.length"
              class="px-3 py-8 text-center text-sm text-neutral-400"
            >
              暂无数据
            </td>
          </tr>
          <tr
            v-for="(row, rowIndex) in displayRows"
            :key="rowIndex"
            class="border-b border-neutral-100 last:border-b-0"
          >
            <td
              v-for="column in columns"
              :key="`${rowIndex}-${column}`"
              class="whitespace-nowrap px-3 py-2 text-neutral-700"
            >
              {{ row[column] ?? '—' }}
            </td>
          </tr>
        </tbody>
      </table>
    </div>
  </div>
</template>
