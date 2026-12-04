import { computed, onBeforeUnmount, ref, watch } from 'vue'
import type { ComputedRef, Ref } from 'vue'
import { useWebSocket } from '@vueuse/core'
import { reportApi } from '@/api/report'
import type { ExportFormat, ExportOptions, ExportTask } from '@/types/report'
import { toast } from '@/utils/feedback'

/** 轮询兜底间隔：WS 断开或消息丢失时仍能恢复任务状态 */
const POLL_INTERVAL_MS = 3000

/** WS 进度消息只携带部分字段，按 taskId 合并到已有任务 */
type ExportProgressPatch = {
  taskId: number
  status?: ExportTask['status']
  progress?: number
  fileName?: string
  downloadUrl?: string
  error?: string
}

export interface UseReportExportReturn {
  tasks: Ref<ExportTask[]>
  active: ComputedRef<ExportTask[]>
  start: (format: ExportFormat, options: ExportOptions) => Promise<void>
  updateFromMessage: (message: ExportProgressPatch) => void
}

function isActiveTask(task: ExportTask): boolean {
  return task.status === 'pending' || task.status === 'running'
}

/**
 * 报告导出任务：创建任务、通过 WebSocket + 3 秒轮询跟踪进度，完成后自动下载。
 * 组件卸载时关闭 WS 并停止轮询。
 */
export function useReportExport(reportId: Ref<number>): UseReportExportReturn {
  const tasks = ref<ExportTask[]>([])
  const active = computed<ExportTask[]>(() => tasks.value.filter(isActiveTask))

  // 已触发过下载的任务，避免 WS 与轮询重复打开下载页
  const downloaded = new Set<number>()
  let pollTimer: ReturnType<typeof setInterval> | null = null
  // 轮询请求进行中标记，避免慢请求与下一次 3 秒 tick 重叠
  let polling = false
  let disposed = false

  // token 为空时不建立连接，避免无效握手
  const token = localStorage.getItem('marketai_token') || ''
  const protocol = location.protocol === 'https:' ? 'wss' : 'ws'
  const wsUrl = token
    ? `${protocol}://${location.host}/ws/report-export?token=${encodeURIComponent(token)}`
    : undefined

  const { data, close } = useWebSocket<string>(wsUrl, {
    immediate: Boolean(token),
    autoReconnect: { retries: 20, delay: 3000 },
  })

  function stopPolling(): void {
    if (!pollTimer) return
    clearInterval(pollTimer)
    pollTimer = null
  }

  function ensurePolling(): void {
    if (disposed || pollTimer) return
    pollTimer = setInterval(() => void pollActive(), POLL_INTERVAL_MS)
  }

  function triggerDownload(task: ExportTask): void {
    if (!task.downloadUrl || downloaded.has(task.taskId)) return
    // 下载地址是相对路径，拼接站点 origin 后在新标签页打开
    const opened = window.open(new URL(task.downloadUrl, window.location.origin).toString(), '_blank')
    if (opened) {
      downloaded.add(task.taskId)
      return
    }
    // 非用户手势触发的 window.open 常被拦截；不标记已下载，用户可改用列表中的手动下载
    toast.info('自动下载被浏览器拦截，请点击下载')
  }

  function updateFromMessage(message: ExportProgressPatch): void {
    const index = tasks.value.findIndex((task) => task.taskId === message.taskId)
    if (index === -1) return
    const current = tasks.value[index]
    // 消息中缺失/为空的字段沿用旧值，避免 WS 消息覆盖 format 等本地信息
    const next: ExportTask = {
      ...current,
      status: message.status ?? current.status,
      progress: message.progress ?? current.progress,
      fileName: message.fileName ?? current.fileName,
      downloadUrl: message.downloadUrl ?? current.downloadUrl,
      error: message.error ?? current.error,
    }
    tasks.value[index] = next
    if (next.status === 'completed') triggerDownload(next)
  }

  async function pollActive(): Promise<void> {
    if (disposed || polling) return
    const pending = tasks.value.filter(isActiveTask)
    if (!pending.length) {
      stopPolling()
      return
    }
    polling = true
    const id = reportId.value
    try {
      await Promise.all(
        pending.map(async (task) => {
          try {
            const latest = await reportApi.getExportTask(id, task.taskId)
            // 请求返回时组件可能已卸载，不再触发状态更新与自动下载
            if (disposed) return
            updateFromMessage(latest)
          } catch {
            // 单次查询失败不终止轮询，下一轮继续重试
          }
        }),
      )
    } finally {
      polling = false
    }
  }

  async function start(format: ExportFormat, options: ExportOptions): Promise<void> {
    const task = await reportApi.exportReport(reportId.value, { format, options })
    // 新任务置顶；同一 taskId 重复返回时合并，避免出现两条
    const index = tasks.value.findIndex((item) => item.taskId === task.taskId)
    if (index === -1) {
      tasks.value = [task, ...tasks.value]
    } else {
      tasks.value[index] = { ...tasks.value[index], ...task }
    }
    ensurePolling()
  }

  // 进度消息是 JSON 文本；心跳等非 JSON 消息直接忽略
  watch(data, (raw) => {
    if (!raw) return
    try {
      const parsed = JSON.parse(raw) as ExportProgressPatch
      if (!parsed || typeof parsed.taskId !== 'number') return
      updateFromMessage(parsed)
    } catch {
      // 非 JSON 消息无需处理
    }
  })

  onBeforeUnmount(() => {
    disposed = true
    stopPolling()
    close()
  })

  return { tasks, active, start, updateFromMessage }
}
