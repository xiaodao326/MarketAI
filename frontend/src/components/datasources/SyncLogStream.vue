<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useWebSocket } from '@vueuse/core'
import { ClipboardDocumentListIcon } from '@heroicons/vue/24/outline'
import AppBadge from '@/components/ui/AppBadge.vue'
import AppEmpty from '@/components/ui/AppEmpty.vue'
import type { SyncLog } from '@/types/datasource'

const props = defineProps<{
  initialLogs: SyncLog[]
}>()

/** 后端 WS 消息在 SyncLog 基础上补充了 sourceName */
type SyncLogRow = SyncLog & { sourceName?: string | null }

const MAX_LOGS = 50

// 去重（按 id）并截断，保证列表最多保留 50 条
function normalize(list: SyncLog[]): SyncLog[] {
  const seen = new Set<number>()
  const result: SyncLog[] = []
  for (const log of list) {
    if (!log || typeof log.id !== 'number' || seen.has(log.id)) continue
    seen.add(log.id)
    result.push(log)
  }
  return result.slice(0, MAX_LOGS)
}

const logs = ref<SyncLog[]>(normalize(props.initialLogs))

// 父组件加载/刷新初始日志时替换列表；WS 增量只负责前置插入
watch(
  () => props.initialLogs,
  (list) => {
    logs.value = normalize(list ?? [])
  },
  { deep: true },
)

// token 为空时不建立连接，避免无效握手
const token = localStorage.getItem('marketai_token') || ''
const protocol = location.protocol === 'https:' ? 'wss' : 'ws'
const wsUrl = token
  ? `${protocol}://${location.host}/ws/sync-logs?token=${encodeURIComponent(token)}`
  : undefined

const { data, status } = useWebSocket<string>(wsUrl, {
  immediate: Boolean(token),
  autoReconnect: { retries: 20, delay: 3000 },
})

// data 是原始 JSON 字符串；解析失败（如心跳）直接忽略
watch(data, (raw) => {
  if (!raw) return
  try {
    const parsed = JSON.parse(raw) as SyncLog
    if (!parsed || typeof parsed.id !== 'number') return
    logs.value = normalize([parsed, ...logs.value])
  } catch {
    // 非 JSON 消息无需处理
  }
})

const connectionMeta = computed<{
  label: string
  tone: 'success' | 'warning' | 'neutral'
}>(() => {
  if (!token) return { label: '已断开', tone: 'neutral' }
  if (status.value === 'OPEN') return { label: '已连接', tone: 'success' }
  if (status.value === 'CONNECTING') return { label: '连接中', tone: 'warning' }
  return { label: '已断开', tone: 'neutral' }
})

const STATUS_META: Record<
  SyncLog['status'],
  { label: string; tone: 'success' | 'danger' | 'warning' }
> = {
  success: { label: '成功', tone: 'success' },
  failed: { label: '失败', tone: 'danger' },
  partial: { label: '部分成功', tone: 'warning' },
}

function statusMeta(statusValue: SyncLog['status']): {
  label: string
  tone: 'success' | 'danger' | 'warning' | 'neutral'
} {
  return STATUS_META[statusValue] ?? { label: statusValue, tone: 'neutral' }
}

function sourceLabel(log: SyncLog): string {
  const row = log as SyncLogRow
  return row.sourceName || log.sourceCode || `数据源 #${log.sourceId}`
}

// 后端时间形如 "2026-12-03 10:00:00" 或 ISO，统一展示为 MM-DD HH:mm:ss
function formatTime(value: string | null | undefined): string {
  if (!value) return '—'
  const text = value.replace('T', ' ').split('.')[0]
  return text.length >= 16 ? text.slice(5) : text
}
</script>

<template>
  <div
    class="rounded-xl bg-[color:var(--color-surface)] border border-[color:var(--color-border)] shadow-card p-5"
  >
    <div class="flex items-center justify-between gap-3 mb-4">
      <div class="flex items-center gap-2">
        <h3 class="text-sm font-semibold text-neutral-700 dark:text-neutral-200">
          实时同步日志
        </h3>
        <span class="text-xs text-neutral-400">最近 {{ logs.length }} 条</span>
      </div>
      <AppBadge :tone="connectionMeta.tone" dot>{{ connectionMeta.label }}</AppBadge>
    </div>

    <ul v-if="logs.length" class="space-y-1.5 max-h-80 overflow-y-auto -mx-1 px-1">
      <li
        v-for="log in logs"
        :key="log.id"
        class="flex flex-col sm:flex-row sm:items-start gap-1 sm:gap-3 rounded-lg px-2.5 py-2 hover:bg-[color:var(--color-surface-muted)]/50 transition-colors animate-fade-in"
      >
        <span class="text-[11px] sm:text-xs tabular-nums text-neutral-400 sm:w-28 flex-shrink-0">
          {{ formatTime(log.startedAt || log.completedAt) }}
        </span>
        <div class="min-w-0 flex-1">
          <div class="flex items-center gap-2 flex-wrap">
            <span class="text-sm font-medium text-neutral-800 dark:text-neutral-100 truncate">
              {{ sourceLabel(log) }}
            </span>
            <AppBadge :tone="statusMeta(log.status).tone">
              {{ statusMeta(log.status).label }}
            </AppBadge>
            <span class="text-xs text-neutral-400 tabular-nums">
              {{ log.recordsCount }} 条
            </span>
          </div>
          <p class="text-xs text-neutral-500 dark:text-neutral-400 mt-0.5 line-clamp-2">
            {{ log.errorMessage || '同步完成' }}
          </p>
        </div>
      </li>
    </ul>

    <AppEmpty
      v-else
      size="sm"
      :icon="ClipboardDocumentListIcon"
      title="暂无同步日志"
      description="数据源同步完成后，日志会实时出现在这里"
    />
  </div>
</template>
