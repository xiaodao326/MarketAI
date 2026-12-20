<script setup lang="ts">
import { computed } from 'vue'
import type { DataSourceItem, DataSyncLogItem } from '@/types/datasource'
import AppBadge from '@/components/ui/AppBadge.vue'

const props = defineProps<{
  logs: DataSyncLogItem[]
  sources: DataSourceItem[]
  loading?: boolean
}>()

const sourceNameById = computed(() => {
  const map: Record<number, string> = {}
  for (const s of props.sources) {
    map[s.id] = s.name
  }
  return map
})

function statusBadge(status: string): { label: string; tone: 'success' | 'warning' | 'danger' | 'neutral' } {
  switch (status) {
    case 'success': return { label: '成功', tone: 'success' }
    case 'partial': return { label: '部分成功', tone: 'warning' }
    case 'failed':  return { label: '失败', tone: 'danger' }
    default:        return { label: status, tone: 'neutral' }
  }
}

function syncTypeLabel(type: string) {
  switch (type) {
    case 'scheduled': return '定时调度'
    case 'manual':    return '手动触发'
    case 'triggered': return '事件触发'
    default:          return type
  }
}

function formatTime(val: string | null) {
  if (!val) return '-'
  const d = new Date(val.replace(' ', 'T'))
  if (isNaN(d.getTime())) return val
  return d.toLocaleString('zh-CN', { month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', second: '2-digit' })
}
</script>

<template>
  <div class="rounded-xl bg-[color:var(--color-surface)] border border-[color:var(--color-border)] shadow-card overflow-hidden">
    <div class="overflow-x-auto">
      <table class="w-full text-xs">
        <thead class="bg-[color:var(--color-surface-muted)] text-neutral-500 dark:text-neutral-400 border-b border-[color:var(--color-border)]">
          <tr>
            <th class="text-left font-medium px-4 py-3">数据源</th>
            <th class="text-left font-medium px-4 py-3">触发方式</th>
            <th class="text-left font-medium px-4 py-3">状态</th>
            <th class="text-right font-medium px-4 py-3">入库条数</th>
            <th class="text-right font-medium px-4 py-3">耗时</th>
            <th class="text-left font-medium px-4 py-3">开始时间</th>
            <th class="text-left font-medium px-4 py-3">详情 / 错误说明</th>
          </tr>
        </thead>
        <tbody class="divide-y divide-[color:var(--color-border)]">
          <tr v-if="loading && !logs.length">
            <td colspan="7" class="px-4 py-8 text-center text-neutral-400">正在加载同步日志…</td>
          </tr>
          <tr v-else-if="!logs.length">
            <td colspan="7" class="px-4 py-10 text-center text-neutral-400">暂无采集同步记录，点击上方数据源「同步」开始第一次采集</td>
          </tr>
          <tr
            v-for="log in logs"
            :key="log.id"
            class="hover:bg-[color:var(--color-surface-muted)]/60 transition-colors"
          >
            <td class="px-4 py-3 font-medium text-neutral-900 dark:text-neutral-100 whitespace-nowrap">
              {{ sourceNameById[log.sourceId] || `#${log.sourceId}` }}
            </td>
            <td class="px-4 py-3 text-neutral-600 dark:text-neutral-300 whitespace-nowrap">
              {{ syncTypeLabel(log.syncType) }}
            </td>
            <td class="px-4 py-3 whitespace-nowrap">
              <AppBadge :tone="statusBadge(log.status).tone" dot size="sm">
                {{ statusBadge(log.status).label }}
              </AppBadge>
            </td>
            <td class="px-4 py-3 text-right font-semibold tabular-nums text-neutral-900 dark:text-neutral-100">
              {{ log.recordsCount.toLocaleString() }}
            </td>
            <td class="px-4 py-3 text-right tabular-nums text-neutral-500">
              {{ log.durationMs >= 1000 ? `${(log.durationMs / 1000).toFixed(1)}s` : `${log.durationMs}ms` }}
            </td>
            <td class="px-4 py-3 font-mono text-[11px] text-neutral-500 whitespace-nowrap">
              {{ formatTime(log.startedAt) }}
            </td>
            <td class="px-4 py-3 text-neutral-500 dark:text-neutral-400 max-w-xs truncate" :title="log.errorMessage || '正常完成'">
              <span v-if="log.errorMessage" class="text-red-600 dark:text-red-400">{{ log.errorMessage }}</span>
              <span v-else class="text-neutral-400">—</span>
            </td>
          </tr>
        </tbody>
      </table>
    </div>
  </div>
</template>
