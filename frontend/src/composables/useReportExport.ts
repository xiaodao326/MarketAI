import { computed, onBeforeUnmount, ref, watch } from 'vue'
import type { ComputedRef, Ref } from 'vue'
import { useWebSocket } from '@vueuse/core'
import { reportApi } from '@/api/report'
import type { ExportFormat, ExportOptions, ExportTask } from '@/types/report'
import { toast } from '@/utils/feedback'

/** 轮询兜底间隔：WS 断开或消息丢失时仍能恢复任务状态 */
const POLL_INTERVAL_MS = 3000

/** 刷新后恢复导出任务用的 localStorage 前缀，按报告隔离 */
const STORAGE_PREFIX = 'marketai_report_exports:'

/** 任务不存在 / 下载已过期：恢复与轮询时直接丢弃本地记录 */
const GONE_TASK_CODES = new Set([7011, 7012])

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

function storageKey(reportId: number): string {
  return `${STORAGE_PREFIX}${reportId}`
}

/** 本地记录可能来自旧版本或被手动篡改，只接受字段完整的条目 */
function isStoredTask(value: unknown): value is ExportTask {
  if (!value || typeof value !== 'object') return false
  const task = value as Partial<ExportTask>
  return (
    typeof task.taskId === 'number' &&
    typeof task.format === 'string' &&
    typeof task.status === 'string'
  )
}

/** 业务错误码在 request.ts 中挂在 Error.code 上 */
function isTaskGone(error: unknown): boolean {
  const code = (error as { code?: number } | null)?.code
  return typeof code === 'number' && GONE_TASK_CODES.has(code)
}

/**
 * 报告导出任务：创建任务、通过 WebSocket + 3 秒轮询跟踪进度，完成后自动下载。
 * 任务记录按报告持久化到 localStorage，刷新页面后可恢复 7 天内的导出文件。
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

  /** 读取当前报告的本地任务记录；解析失败时返回空数组 */
  function readStoredTasks(id: number): ExportTask[] {
    try {
      const raw = localStorage.getItem(storageKey(id))
      if (!raw) return []
      const parsed: unknown = JSON.parse(raw)
      return Array.isArray(parsed) ? parsed.filter(isStoredTask) : []
    } catch {
      return []
    }
  }

  /** 持久化当前任务的完整状态；localStorage 不可用时忽略 */
  function persist(): void {
    const id = reportId.value
    if (!id) return
    try {
      if (!tasks.value.length) {
        localStorage.removeItem(storageKey(id))
        return
      }
      localStorage.setItem(storageKey(id), JSON.stringify(tasks.value))
    } catch {
      // 隐私模式或配额不足时忽略，内存中的任务仍可继续使用
    }
  }

  /** 合并进度补丁：消息中缺失/为空的字段沿用旧值 */
  function mergePatch(current: ExportTask, patch: ExportProgressPatch): ExportTask {
    return {
      ...current,
      status: patch.status ?? current.status,
      progress: patch.progress ?? current.progress,
      fileName: patch.fileName ?? current.fileName,
      downloadUrl: patch.downloadUrl ?? current.downloadUrl,
      error: patch.error ?? current.error,
    }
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
    const next = mergePatch(tasks.value[index], message)
    tasks.value[index] = next
    persist()
    if (next.status === 'completed') triggerDownload(next)
  }

  /** 丢弃已不存在/已过期的任务，并清理本地记录 */
  function removeTask(taskId: number): void {
    const index = tasks.value.findIndex((task) => task.taskId === taskId)
    if (index === -1) return
    tasks.value.splice(index, 1)
    persist()
  }

  /**
   * 刷新恢复：先载入本地任务（含已完成任务），再逐个查询最新状态。
   * 恢复的已完成任务不自动下载，列表中的“下载”链接就是恢复路径。
   */
  async function rehydrate(): Promise<void> {
    const id = reportId.value
    if (!id) return
    const stored = readStoredTasks(id)
    if (!stored.length) return

    const existing = new Set(tasks.value.map((task) => task.taskId))
    tasks.value = [
      ...tasks.value,
      ...stored.filter((task) => !existing.has(task.taskId)),
    ]

    const results = await Promise.all(
      stored.map(async (task) => {
        try {
          const latest = await reportApi.getExportTask(id, task.taskId)
          return { taskId: task.taskId, latest, gone: false }
        } catch (error) {
          // 网络错误保留本地状态，下一轮轮询继续重试；7011/7012 才丢弃
          return { taskId: task.taskId, latest: null, gone: isTaskGone(error) }
        }
      }),
    )
    if (disposed) return

    for (const result of results) {
      if (result.gone) {
        removeTask(result.taskId)
        continue
      }
      if (!result.latest) continue
      const index = tasks.value.findIndex((task) => task.taskId === result.taskId)
      if (index !== -1) {
        tasks.value[index] = mergePatch(tasks.value[index], result.latest)
      }
    }
    persist()
    if (tasks.value.some(isActiveTask)) ensurePolling()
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
          } catch (error) {
            // 任务被清理或下载过期时移除本地记录；其余错误下一轮继续重试
            if (!disposed && isTaskGone(error)) removeTask(task.taskId)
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
    persist()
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

  // 切换报告时重置内存任务并载入新报告的本地记录，避免记录串报告
  watch(reportId, () => {
    tasks.value = []
    downloaded.clear()
    stopPolling()
    void rehydrate()
  })

  // 首次进入时恢复上次未完成/已完成的导出任务
  void rehydrate()

  onBeforeUnmount(() => {
    disposed = true
    stopPolling()
    close()
  })

  return { tasks, active, start, updateFromMessage }
}
