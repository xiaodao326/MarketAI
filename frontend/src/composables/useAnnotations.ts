import { computed, onBeforeUnmount, ref, toValue, watch } from 'vue'
import type { MaybeRefOrGetter, Ref } from 'vue'
import { useDebounceFn } from '@vueuse/core'
import { annotationApi } from '@/api/annotation'
import { toast } from '@/utils/feedback'
import type {
  Annotation,
  AnnotationComment,
  AnnotationFilter,
  AiSuggestion,
  ApplySuggestionResult,
  ConvertTaskResult,
  CreateAnnotationPayload,
} from '@/types/annotation'

/** WS 事件合并窗口：一次写操作可能广播多条消息，合并为一次重拉 */
const RELOAD_DEBOUNCE_MS = 300

/** 断线重连退避上限 */
const MAX_RECONNECT_DELAY_MS = 30_000

/** 已关闭（非待讨论）状态：已解决或已转任务 */
function isClosed(annotation: Annotation): boolean {
  return annotation.status !== 'open'
}

export interface UseAnnotationsReturn {
  annotations: Ref<Annotation[]>
  loading: Ref<boolean>
  activeId: Ref<number | null>
  filter: Ref<AnnotationFilter>
  hideResolved: Ref<boolean>
  visibleAnnotations: Ref<Annotation[]>
  activeAnnotation: Ref<Annotation | null>
  load: () => Promise<void>
  create: (payload: CreateAnnotationPayload) => Promise<Annotation>
  resolve: (id: number) => Promise<Annotation>
  reopen: (id: number) => Promise<Annotation>
  remove: (id: number) => Promise<void>
  convertToTask: (id: number) => Promise<ConvertTaskResult>
  addComment: (id: number, content: string) => Promise<AnnotationComment>
  updateComment: (id: number, commentId: number, content: string) => Promise<AnnotationComment>
  deleteComment: (id: number, commentId: number) => Promise<void>
  aiSuggest: (id: number) => Promise<AiSuggestion>
  applyAi: (id: number) => Promise<ApplySuggestionResult>
  connect: () => void
  disconnect: () => void
  setActive: (id: number | null) => void
}

/**
 * 报告批注状态：加载列表、CRUD、AI 建议与 WebSocket 实时同步。
 * 收到任意事件后防抖重拉列表；提及事件额外弹 toast；重连成功后同样重拉。
 */
export function useAnnotations(reportId: MaybeRefOrGetter<number>): UseAnnotationsReturn {
  const annotations = ref<Annotation[]>([])
  const loading = ref(false)
  const activeId = ref<number | null>(null)
  const filter = ref<AnnotationFilter>('all')
  const hideResolved = ref(false)

  const visibleAnnotations = computed(() =>
    annotations.value.filter((annotation) => {
      if (filter.value === 'open' && isClosed(annotation)) return false
      if (filter.value === 'resolved' && !isClosed(annotation)) return false
      // “隐藏已解决”与“已解决”筛选同时生效时以筛选为准，避免列表恒为空
      if (hideResolved.value && filter.value !== 'resolved' && isClosed(annotation)) return false
      return true
    }),
  )

  const activeAnnotation = computed(
    () => annotations.value.find((annotation) => annotation.id === activeId.value) ?? null,
  )

  /** 用最新 VO 替换列表中的同 id 批注；不存在时插入到顶部 */
  function upsert(annotation: Annotation): void {
    const index = annotations.value.findIndex((item) => item.id === annotation.id)
    if (index === -1) {
      annotations.value = [annotation, ...annotations.value]
    } else {
      annotations.value[index] = annotation
    }
  }

  function findAnnotation(id: number): Annotation | null {
    return annotations.value.find((annotation) => annotation.id === id) ?? null
  }

  async function load(): Promise<void> {
    const id = toValue(reportId)
    if (!Number.isInteger(id) || id <= 0) {
      annotations.value = []
      return
    }
    loading.value = true
    try {
      annotations.value = await annotationApi.list(id)
      // 当前激活的批注可能已被他人删除
      if (activeId.value !== null && !findAnnotation(activeId.value)) {
        activeId.value = null
      }
    } finally {
      loading.value = false
    }
  }

  async function create(payload: CreateAnnotationPayload): Promise<Annotation> {
    const created = await annotationApi.create(toValue(reportId), payload)
    upsert(created)
    activeId.value = created.id
    return created
  }

  async function resolve(id: number): Promise<Annotation> {
    const updated = await annotationApi.resolve(id)
    upsert(updated)
    return updated
  }

  async function reopen(id: number): Promise<Annotation> {
    const updated = await annotationApi.update(id, { status: 'open' })
    upsert(updated)
    return updated
  }

  async function remove(id: number): Promise<void> {
    await annotationApi.remove(id)
    annotations.value = annotations.value.filter((annotation) => annotation.id !== id)
    if (activeId.value === id) activeId.value = null
  }

  async function convertToTask(id: number): Promise<ConvertTaskResult> {
    const result = await annotationApi.convertToTask(id)
    upsert(result.annotation)
    return result
  }

  async function addComment(id: number, content: string): Promise<AnnotationComment> {
    const comment = await annotationApi.addComment(id, { content })
    const target = findAnnotation(id)
    if (target) target.comments = [...target.comments, comment]
    return comment
  }

  async function updateComment(
    id: number,
    commentId: number,
    content: string,
  ): Promise<AnnotationComment> {
    const updated = await annotationApi.updateComment(id, commentId, { content })
    const target = findAnnotation(id)
    if (target) {
      target.comments = target.comments.map((comment) =>
        comment.id === commentId ? updated : comment,
      )
    }
    return updated
  }

  async function deleteComment(id: number, commentId: number): Promise<void> {
    await annotationApi.deleteComment(id, commentId)
    const target = findAnnotation(id)
    if (target) {
      target.comments = target.comments.filter((comment) => comment.id !== commentId)
    }
  }

  async function aiSuggest(id: number): Promise<AiSuggestion> {
    const suggestion = await annotationApi.aiSuggest(id)
    // 手动生成会同时插入一条 AI 评论，先本地追加，WS 事件随后会再次刷新
    const target = findAnnotation(id)
    if (target && !target.comments.some((comment) => comment.id === suggestion.comment.id)) {
      target.comments = [...target.comments, suggestion.comment]
    }
    return suggestion
  }

  async function applyAi(id: number): Promise<ApplySuggestionResult> {
    const result = await annotationApi.applyAi(id)
    upsert(result.annotation)
    return result
  }

  function setActive(id: number | null): void {
    activeId.value = id
  }

  // —— WebSocket 实时同步 ——
  let socket: WebSocket | null = null
  let reconnectTimer: number | null = null
  let reconnectAttempts = 0
  // 用户主动 disconnect 或组件卸载后不再重连
  let shouldReconnect = false
  let connectedOnce = false
  let disposed = false

  const scheduleReload = useDebounceFn(() => {
    void load().catch(() => {
      // WS 触发的刷新失败不打断编辑，下一次事件或重连会再试
    })
  }, RELOAD_DEBOUNCE_MS)

  /** WS 地址：reportId 定位报告，token 通过 query 传给握手拦截器 */
  function resolveWsUrl(): string | null {
    const id = toValue(reportId)
    const token = localStorage.getItem('marketai_token')
    if (!Number.isInteger(id) || id <= 0 || !token) return null
    const protocol = location.protocol === 'https:' ? 'wss' : 'ws'
    return `${protocol}://${location.host}/ws/report-annotations/${id}?token=${encodeURIComponent(token)}`
  }

  function scheduleReconnect(): void {
    if (!shouldReconnect || disposed || reconnectTimer !== null) return
    const delay = Math.min(MAX_RECONNECT_DELAY_MS, 1_000 * 2 ** reconnectAttempts)
    reconnectAttempts += 1
    reconnectTimer = window.setTimeout(() => {
      reconnectTimer = null
      connect()
    }, delay)
  }

  function connect(): void {
    if (disposed) return
    shouldReconnect = true
    if (socket) return
    const url = resolveWsUrl()
    if (!url) return

    const current = new WebSocket(url)
    socket = current
    current.onopen = () => {
      reconnectAttempts = 0
      // 首次连接前的数据由页面主动 load，重连成功后补拉期间可能漏掉的事件
      if (connectedOnce) scheduleReload()
      connectedOnce = true
    }
    current.onmessage = (event) => {
      let message: { type?: string } | null = null
      try {
        message = JSON.parse(String(event.data)) as { type?: string }
      } catch {
        message = null
      }
      if (message?.type === 'mention') {
        toast.info('你在批注讨论中被提及')
      }
      scheduleReload()
    }
    current.onclose = () => {
      if (socket === current) socket = null
      scheduleReconnect()
    }
    current.onerror = () => {
      current.close()
    }
  }

  function disconnect(): void {
    shouldReconnect = false
    connectedOnce = false
    if (reconnectTimer !== null) {
      window.clearTimeout(reconnectTimer)
      reconnectTimer = null
    }
    const current = socket
    socket = null
    current?.close()
  }

  // 切换报告时清空旧批注并重新订阅，避免不同报告的数据串台
  watch(
    () => toValue(reportId),
    (next, prev) => {
      if (next === prev) return
      annotations.value = []
      activeId.value = null
      reconnectAttempts = 0
      disconnect()
      if (next > 0) {
        void load().catch(() => {})
        connect()
      }
    },
  )

  onBeforeUnmount(() => {
    disposed = true
    disconnect()
    scheduleReload.cancel()
  })

  return {
    annotations,
    loading,
    activeId,
    filter,
    hideResolved,
    visibleAnnotations,
    activeAnnotation,
    load,
    create,
    resolve,
    reopen,
    remove,
    convertToTask,
    addComment,
    updateComment,
    deleteComment,
    aiSuggest,
    applyAi,
    connect,
    disconnect,
    setActive,
  }
}
