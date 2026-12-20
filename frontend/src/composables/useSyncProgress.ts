import { ref, onUnmounted } from 'vue'
import type { SyncProgressEvent } from '@/types/datasource'

/**
 * 订阅 /ws/datasources/sync 实时采集进度 WebSocket
 * 支持自动指数退避重连与最近事件流记录
 */
export function useSyncProgress(onEvent?: (ev: SyncProgressEvent) => void) {
  const connected = ref(false)
  const active = ref(false)
  const latestEvent = ref<SyncProgressEvent | null>(null)
  const recentEvents = ref<SyncProgressEvent[]>([])

  let ws: WebSocket | null = null
  let reconnectTimer: ReturnType<typeof setTimeout> | null = null
  let closedManually = false
  let retryDelay = 2000

  function buildWsUrl() {
    const proto = window.location.protocol === 'https:' ? 'wss:' : 'ws:'
    return `${proto}//${window.location.host}/ws/datasources/sync`
  }

  function connect() {
    if (ws && (ws.readyState === WebSocket.OPEN || ws.readyState === WebSocket.CONNECTING)) {
      return
    }
    closedManually = false
    try {
      ws = new WebSocket(buildWsUrl())
    } catch {
      scheduleReconnect()
      return
    }

    ws.onopen = () => {
      connected.value = true
      retryDelay = 2000
    }

    ws.onmessage = (msg) => {
      try {
        const ev = JSON.parse(msg.data) as SyncProgressEvent
        latestEvent.value = ev
        recentEvents.value = [ev, ...recentEvents.value].slice(0, 20)
        if (ev.phase === 'start' || ev.phase === 'progress' || ev.phase === 'source-done') {
          active.value = true
        } else if (ev.phase === 'done' || ev.phase === 'error') {
          active.value = false
        }
        onEvent?.(ev)
      } catch {
        // 忽略非 JSON 心跳帧
      }
    }

    ws.onclose = () => {
      connected.value = false
      ws = null
      if (!closedManually) {
        scheduleReconnect()
      }
    }

    ws.onerror = () => {
      connected.value = false
    }
  }

  function scheduleReconnect() {
    if (reconnectTimer) clearTimeout(reconnectTimer)
    reconnectTimer = setTimeout(() => {
      retryDelay = Math.min(retryDelay * 1.5, 15000)
      connect()
    }, retryDelay)
  }

  function disconnect() {
    closedManually = true
    if (reconnectTimer) {
      clearTimeout(reconnectTimer)
      reconnectTimer = null
    }
    if (ws) {
      ws.close()
      ws = null
    }
    connected.value = false
  }

  onUnmounted(disconnect)

  return {
    connected,
    active,
    latestEvent,
    recentEvents,
    connect,
    disconnect,
  }
}
