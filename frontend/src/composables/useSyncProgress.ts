import { computed, ref, watch } from 'vue'
import { useWebSocket } from '@vueuse/core'

export interface SyncProgressMessage {
  type: 'sync_started' | 'sync_progress' | 'sync_completed' | 'sync_failed' | string
  sourceCode?: string | null
  projectId?: number | null
  keyword?: string | null
  processed: number
  total: number
  status: 'running' | 'success' | 'failed' | 'partial' | string
  message?: string | null
  timestamp?: string | null
}

/**
 * 订阅 /ws/datasource-sync 实时采集进度推送（携带 JWT token 认证）。
 * 复用 @vueuse/core 的 useWebSocket 自动重连，并在任务结束时通知调用方刷新统计与日志。
 */
export function useSyncProgress(onFinished?: (ev: SyncProgressMessage) => void) {
  const active = ref(false)
  const latestEvent = ref<SyncProgressMessage | null>(null)

  const token = localStorage.getItem('marketai_token') || ''
  const protocol = location.protocol === 'https:' ? 'wss' : 'ws'
  const wsUrl = token
    ? `${protocol}://${location.host}/ws/datasource-sync?token=${encodeURIComponent(token)}`
    : undefined

  const { data, status } = useWebSocket<string>(wsUrl, {
    immediate: Boolean(token),
    autoReconnect: { retries: 20, delay: 3000 },
  })

  const connected = computed(() => Boolean(token) && status.value === 'OPEN')

  const progressPercent = computed(() => {
    const ev = latestEvent.value
    if (!ev) return 0
    if (ev.type === 'sync_completed' || ev.type === 'sync_failed') return 100
    if (ev.total > 0) return Math.min(100, Math.max(8, Math.round((ev.processed / ev.total) * 100)))
    return 15
  })

  watch(data, (raw) => {
    if (!raw) return
    try {
      const parsed = JSON.parse(raw) as SyncProgressMessage
      if (!parsed || typeof parsed.type !== 'string') return
      latestEvent.value = parsed
      if (parsed.type === 'sync_started' || parsed.type === 'sync_progress') {
        active.value = true
      } else if (parsed.type === 'sync_completed' || parsed.type === 'sync_failed') {
        active.value = false
        onFinished?.(parsed)
      }
    } catch {
      // 忽略非 JSON 心跳帧
    }
  })

  function dismissBanner(): void {
    active.value = false
    latestEvent.value = null
  }

  return {
    connected,
    active,
    latestEvent,
    progressPercent,
    dismissBanner,
  }
}
