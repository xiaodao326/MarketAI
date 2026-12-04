import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import type { ComputedRef, Ref } from 'vue'
import { useDebounceFn, useNow } from '@vueuse/core'
import { reportApi } from '@/api/report'
import { useReportStore } from '@/stores/report'
import { toast } from '@/utils/feedback'
import type {
  CoverConfig,
  ReportBlock,
  ReportBlockType,
  ReportSettings,
  ReportTemplate,
} from '@/types/report'
import {
  cloneTemplateBlocks,
  createBlock,
  estimateBlocksBytes,
  normalizeBlockOrders,
} from '@/utils/reportBlocks'

/** 撤销栈上限 */
const HISTORY_LIMIT = 50
/** 同 key 连续编辑的合并窗口（毫秒） */
const HISTORY_MERGE_WINDOW_MS = 500
/** 自动保存防抖时间（毫秒） */
const SAVE_DEBOUNCE_MS = 2000
/** 后端允许的最大 block 数 */
const MAX_BLOCKS = 200
/** 后端允许的 blocks 序列化上限（1 MiB） */
const MAX_BLOCKS_BYTES = 1024 * 1024

interface EditorSnapshot {
  title: string
  blocks: ReportBlock[]
  coverConfig: CoverConfig
  settings: ReportSettings
  templateCode: string | null
}

export interface UseReportEditorReturn {
  blocks: Ref<ReportBlock[]>
  title: Ref<string>
  coverConfig: Ref<CoverConfig>
  settings: Ref<ReportSettings>
  templateCode: Ref<string | null>
  loading: Ref<boolean>
  error: Ref<string>
  canUndo: ComputedRef<boolean>
  canRedo: ComputedRef<boolean>
  lastSavedLabel: ComputedRef<string>
  load: () => Promise<void>
  addBlock: (type: ReportBlockType, index?: number) => void
  removeBlock: (id: string) => void
  moveBlock: (from: number, to: number) => void
  updateBlock: (id: string, patch: Partial<Pick<ReportBlock, 'config' | 'data'>>) => void
  updateBlockConfig: (id: string, patch: Record<string, unknown>) => void
  updateTitle: (value: string) => void
  updateCover: (patch: Partial<CoverConfig>) => void
  updateSettings: (patch: Partial<ReportSettings>) => void
  applyTemplate: (template: ReportTemplate) => void
  beginHistory: () => void
  commitBlocks: () => void
  undo: () => void
  redo: () => void
  saveNow: () => Promise<boolean>
  retrySave: () => Promise<boolean>
}

/** JSON 深拷贝；编辑器状态只包含 JSON 可序列化值 */
function cloneJSON<T>(value: T): T {
  return JSON.parse(JSON.stringify(value)) as T
}

/**
 * 报告编辑器状态：blocks/标题/封面/设置、全局撤销重做栈、防抖自动保存。
 * 报告元信息与保存状态同步写入 useReportStore，供页面顶栏展示。
 */
export function useReportEditor(reportId: Ref<number>): UseReportEditorReturn {
  const reportStore = useReportStore()

  const blocks = ref<ReportBlock[]>([])
  const title = ref('')
  const coverConfig = ref<CoverConfig>({})
  const settings = ref<ReportSettings>({})
  const templateCode = ref<string | null>(null)
  const loading = ref(false)
  const error = ref('')

  // 历史栈使用 ref 数组，保证 canUndo/canRedo 能跟随变化
  const undoStack = ref<EditorSnapshot[]>([])
  const redoStack = ref<EditorSnapshot[]>([])
  // 合并窗口状态：只记录最近一次 push 的 key 与时间
  let lastPushKey: string | null = null
  let lastPushAt = 0
  // 编辑版本号：保存请求期间发生的新编辑会让它递增，用于避免保存成功后误清脏标记
  let editRevision = 0
  // 进行中的保存 Promise，供并发保存与路由离开等待
  let savePromise: Promise<boolean> | null = null
  // 组件已卸载标记：卸载后不再调度自动保存
  let disposed = false

  const canUndo = computed(() => undoStack.value.length > 0)
  const canRedo = computed(() => redoStack.value.length > 0)

  const now = useNow({ interval: 30_000 })
  const lastSavedLabel = computed(() => {
    const savedAt = reportStore.lastSavedAt
    if (!savedAt) return '未保存'
    const minutes = Math.floor(Math.max(0, now.value.getTime() - savedAt) / 60_000)
    if (minutes < 1) return '已保存 · 刚刚'
    if (minutes < 60) return `已保存 · ${minutes} 分钟前`
    return `已保存 · ${Math.floor(minutes / 60)} 小时前`
  })

  function takeSnapshot(): EditorSnapshot {
    return {
      title: title.value,
      blocks: cloneJSON(blocks.value),
      coverConfig: cloneJSON(coverConfig.value),
      settings: cloneJSON(settings.value),
      templateCode: templateCode.value,
    }
  }

  function restoreSnapshot(snapshot: EditorSnapshot): void {
    title.value = snapshot.title
    blocks.value = cloneJSON(snapshot.blocks)
    coverConfig.value = cloneJSON(snapshot.coverConfig)
    settings.value = cloneJSON(snapshot.settings)
    templateCode.value = snapshot.templateCode
  }

  function resetHistory(): void {
    undoStack.value = []
    redoStack.value = []
    lastPushKey = null
    lastPushAt = 0
  }

  /**
   * 记录当前状态快照。所有调用方都在修改前调用，因此快照即「编辑前状态」。
   * 提供 key 时，500ms 内同 key 的连续调用只保留第一次的编辑前快照，
   * 避免连续输入/一次拖拽产生大量重复快照，同时保证撤销能回到编辑前的值。
   */
  function pushHistory(key?: string): void {
    const nowMs = Date.now()
    const shouldMerge =
      key !== undefined &&
      lastPushKey === key &&
      undoStack.value.length > 0 &&
      nowMs - lastPushAt < HISTORY_MERGE_WINDOW_MS
    if (shouldMerge) {
      // 合并窗口内保留栈顶的编辑前快照，仅刷新合并状态；不清空重做栈
      lastPushKey = key ?? null
      lastPushAt = nowMs
      return
    }
    undoStack.value.push(takeSnapshot())
    if (undoStack.value.length > HISTORY_LIMIT) {
      undoStack.value.shift()
    }
    redoStack.value = []
    lastPushKey = key ?? null
    lastPushAt = nowMs
  }

  /** 记录一次编辑：标脏并递增版本号，供保存竞态检测 */
  function touch(): void {
    reportStore.markDirty()
    editRevision += 1
  }

  /** 结构性修改后统一归一化 order、标脏并防抖保存 */
  function commitBlocks(): void {
    blocks.value = normalizeBlockOrders(blocks.value)
    touch()
    scheduleSave()
  }

  function addBlock(type: ReportBlockType, index?: number): void {
    if (blocks.value.length >= MAX_BLOCKS) {
      toast.warning(`报告最多 ${MAX_BLOCKS} 个内容块`)
      return
    }
    pushHistory()
    const position =
      index === undefined ? blocks.value.length : Math.max(0, Math.min(index, blocks.value.length))
    const next = [...blocks.value]
    next.splice(position, 0, createBlock(type, position))
    blocks.value = next
    commitBlocks()
  }

  function removeBlock(id: string): void {
    const index = blocks.value.findIndex((block) => block.id === id)
    if (index === -1) return
    pushHistory()
    blocks.value = blocks.value.filter((block) => block.id !== id)
    commitBlocks()
  }

  function moveBlock(from: number, to: number): void {
    if (from === to || from < 0 || from >= blocks.value.length) return
    const target = Math.max(0, Math.min(to, blocks.value.length - 1))
    pushHistory()
    const next = [...blocks.value]
    const [moved] = next.splice(from, 1)
    next.splice(target, 0, moved)
    blocks.value = next
    commitBlocks()
  }

  function updateBlock(
    id: string,
    patch: Partial<Pick<ReportBlock, 'config' | 'data'>>,
  ): void {
    const index = blocks.value.findIndex((block) => block.id === id)
    if (index === -1) return
    pushHistory(`block:${id}`)
    const current = blocks.value[index]
    const next = [...blocks.value]
    next[index] = {
      ...current,
      config: patch.config !== undefined ? { ...current.config, ...patch.config } : current.config,
      data: patch.data !== undefined ? { ...current.data, ...patch.data } : current.data,
    }
    blocks.value = next
    commitBlocks()
  }

  function updateBlockConfig(id: string, patch: Record<string, unknown>): void {
    const index = blocks.value.findIndex((block) => block.id === id)
    if (index === -1) return
    pushHistory(`config:${id}`)
    const next = [...blocks.value]
    next[index] = { ...next[index], config: { ...next[index].config, ...patch } }
    blocks.value = next
    commitBlocks()
  }

  function updateTitle(value: string): void {
    pushHistory('title')
    title.value = value
    touch()
    scheduleSave()
  }

  function updateCover(patch: Partial<CoverConfig>): void {
    pushHistory('cover')
    coverConfig.value = { ...coverConfig.value, ...patch }
    touch()
    scheduleSave()
  }

  function updateSettings(patch: Partial<ReportSettings>): void {
    pushHistory('settings')
    settings.value = { ...settings.value, ...patch }
    touch()
    scheduleSave()
  }

  function applyTemplate(template: ReportTemplate): void {
    pushHistory()
    blocks.value = cloneTemplateBlocks(template.defaultBlocks)
    templateCode.value = template.code
    touch()
    scheduleSave()
  }

  /** 拖拽 start 时调用；同 key 在合并窗口内只替换栈顶，不重复入栈 */
  function beginHistory(): void {
    pushHistory('drag')
  }

  function undo(): void {
    const snapshot = undoStack.value.pop()
    if (!snapshot) return
    redoStack.value.push(takeSnapshot())
    restoreSnapshot(snapshot)
    lastPushKey = null
    lastPushAt = 0
    touch()
    scheduleSave()
  }

  function redo(): void {
    const snapshot = redoStack.value.pop()
    if (!snapshot) return
    undoStack.value.push(takeSnapshot())
    restoreSnapshot(snapshot)
    lastPushKey = null
    lastPushAt = 0
    touch()
    scheduleSave()
  }

  async function load(): Promise<void> {
    loading.value = true
    error.value = ''
    // 取消挂起的自动保存，避免加载期间用尚未初始化的空状态覆盖服务器内容
    scheduleSave.cancel()
    try {
      const report = await reportApi.detail(reportId.value)
      // 应用服务器快照前再次取消，防止 GET 期间新调度的保存与加载竞态
      scheduleSave.cancel()
      reportStore.setReport(report)
      title.value = report.title
      coverConfig.value = cloneJSON(report.coverConfig ?? {})
      settings.value = cloneJSON(report.settings ?? {})
      templateCode.value = report.templateCode
      blocks.value = normalizeBlockOrders(
        [...report.blocks].sort((left, right) => left.order - right.order),
      )
      resetHistory()
    } catch (e: unknown) {
      error.value = e instanceof Error ? e.message : '报告加载失败'
    } finally {
      loading.value = false
    }
  }

  async function saveReport(): Promise<boolean> {
    // 加载未完成时绝不保存，避免用空 blocks/标题覆盖服务器上的报告
    if (loading.value) return false
    if (!reportStore.isDirty) return true
    if (reportStore.isSaving) return savePromise ?? true

    // 前端预检：避免把后端必然拒绝的内容发出去
    if (blocks.value.length > MAX_BLOCKS) {
      const message = `报告最多支持 ${MAX_BLOCKS} 个内容块`
      reportStore.setSaveError(message)
      toast.error(message)
      return false
    }
    if (estimateBlocksBytes(blocks.value) > MAX_BLOCKS_BYTES) {
      const message = '报告内容超过 1 MiB，请精简后再保存'
      reportStore.setSaveError(message)
      toast.error(message)
      return false
    }

    // 记录请求发起时的编辑版本；请求期间若继续编辑，成功回调不能直接清掉脏标记
    const revisionAtSave = editRevision
    reportStore.setSaving(true)
    reportStore.setSaveError(null)
    savePromise = (async () => {
      try {
        const saved = await reportApi.update(reportId.value, {
          title: title.value,
          templateCode: templateCode.value,
          description: reportStore.currentReport?.description ?? null,
          coverConfig: coverConfig.value,
          blocks: blocks.value,
          settings: settings.value,
        })
        reportStore.applySaved(saved)
        if (editRevision !== revisionAtSave) {
          // 保存期间有新编辑：重新标脏并再次调度保存（这里不递增版本号）
          reportStore.markDirty()
          if (!disposed) scheduleSave()
        }
        return true
      } catch (e: unknown) {
        reportStore.setSaveError(e instanceof Error ? e.message : '保存失败')
        return false
      } finally {
        reportStore.setSaving(false)
        savePromise = null
      }
    })()
    return savePromise
  }

  const scheduleSave = useDebounceFn(saveReport, SAVE_DEBOUNCE_MS)

  async function saveNow(): Promise<boolean> {
    scheduleSave.cancel()
    // 最多尝试 3 次，覆盖"保存期间又有新编辑"的情况；
    // 只有 store 真正干净时才返回 true，否则交给调用方提示用户
    for (let attempt = 0; attempt < 3; attempt += 1) {
      if (savePromise) {
        const saved = await savePromise
        if (!saved) return false
      }
      if (!reportStore.isDirty) {
        scheduleSave.cancel()
        return true
      }
      const saved = await saveReport()
      if (!saved) return false
    }
    return !reportStore.isDirty
  }

  async function retrySave(): Promise<boolean> {
    return saveNow()
  }

  function handleBeforeUnload(event: BeforeUnloadEvent): void {
    if (!reportStore.isDirty) return
    event.preventDefault()
    event.returnValue = ''
  }

  onMounted(() => {
    window.addEventListener('beforeunload', handleBeforeUnload)
  })

  onBeforeUnmount(() => {
    disposed = true
    window.removeEventListener('beforeunload', handleBeforeUnload)
    scheduleSave.cancel()
  })

  return {
    blocks,
    title,
    coverConfig,
    settings,
    templateCode,
    loading,
    error,
    canUndo,
    canRedo,
    lastSavedLabel,
    load,
    addBlock,
    removeBlock,
    moveBlock,
    updateBlock,
    updateBlockConfig,
    updateTitle,
    updateCover,
    updateSettings,
    applyTemplate,
    beginHistory,
    commitBlocks,
    undo,
    redo,
    saveNow,
    retrySave,
  }
}
