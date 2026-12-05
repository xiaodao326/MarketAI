import { ref, toRaw, watch } from 'vue'
import type { Ref } from 'vue'
import { useWebSocket } from '@vueuse/core'
import { boardApi } from '@/api/board'
import type { CreateTaskInput, UpdateBoardTaskPayload } from '@/api/board'
import { useTeamStore } from '@/stores/team'
import { useUserStore } from '@/stores/user'
import { toast } from '@/utils/feedback'
import type { ActivityLog, BoardComment, BoardGroup, BoardStatus, BoardTask } from '@/types/board'
import type { TeamMember } from '@/types/team'

const STATUSES: BoardStatus[] = ['todo', 'in_progress', 'review', 'done']

/** WebSocket 消息结构：普通事件带 activity，mention 事件不带 */
interface BoardSocketMessage {
  type: string
  actorId: number | null
  data?: unknown
  activity?: ActivityLog
  timestamp?: number
}

function emptyGroup(): BoardGroup {
  return { todo: [], in_progress: [], review: [], done: [] }
}

/** 按 position、id 升序，保证多端数据稳定 */
function sortColumns(group: BoardGroup): BoardGroup {
  const sortList = (list: BoardTask[]) =>
    [...list].sort((a, b) => a.position - b.position || a.id - b.id)
  return {
    todo: sortList(group.todo ?? []),
    in_progress: sortList(group.in_progress ?? []),
    review: sortList(group.review ?? []),
    done: sortList(group.done ?? []),
  }
}

/**
 * 项目看板状态：任务分组、CRUD、拖拽乐观更新与 WebSocket 实时同步。
 * 所有变更先更新本地 columns，再与后端对齐；失败时回滚并重拉。
 */
export function useBoard(projectId: Ref<number>) {
  const teamStore = useTeamStore()
  const userStore = useUserStore()

  const columns = ref<BoardGroup>(emptyGroup())
  const members = ref<TeamMember[]>([])
  const activities = ref<ActivityLog[]>([])
  const loading = ref(false)
  const activitiesLoading = ref(false)
  const hasMoreActivities = ref(false)

  // connect/disconnect 由页面生命周期控制，句柄保存在闭包中
  let stopWatch: (() => void) | null = null
  let closeSocket: (() => void) | null = null
  // 拖拽开始时的快照：必须在 @start 阶段拍，此时 v-model 数组尚未被改写
  let startSnapshot: BoardGroup | null = null

  function findTask(id: number): BoardTask | undefined {
    for (const status of STATUSES) {
      const task = columns.value[status].find((item) => item.id === id)
      if (task) return task
    }
    return undefined
  }

  function sortInPlace(list: BoardTask[]): void {
    list.sort((a, b) => a.position - b.position || a.id - b.id)
  }

  function removeTaskById(id: number): void {
    for (const status of STATUSES) {
      const list = columns.value[status]
      const index = list.findIndex((item) => item.id === id)
      if (index !== -1) list.splice(index, 1)
    }
  }

  /** 按 id 去重后插入任务所属列并重排；状态变化时会自动迁移列 */
  function upsertTask(task: BoardTask): void {
    removeTaskById(task.id)
    const list = columns.value[task.status]
    list.push(task)
    sortInPlace(list)
  }

  function prependActivity(activity: ActivityLog): void {
    if (activities.value.some((item) => item.id === activity.id)) return
    activities.value = [activity, ...activities.value]
  }

  async function load(): Promise<void> {
    loading.value = true
    try {
      const group = await boardApi.listTasks(projectId.value)
      columns.value = sortColumns(group)
    } catch (e) {
      toast.error(e instanceof Error ? e.message : '看板加载失败')
    } finally {
      loading.value = false
    }
  }

  async function loadMembers(): Promise<void> {
    try {
      await teamStore.ensureReady()
      const teamId = teamStore.currentTeam?.id
      if (!teamId) return
      const list = await teamStore.fetchMembers(teamId)
      members.value = list.filter((member) => member.status === 'active')
    } catch {
      toast.error('团队成员加载失败')
    }
  }

  /** 去重并保持先后顺序（活动流按时间倒序） */
  function mergeActivities(list: ActivityLog[]): ActivityLog[] {
    const seen = new Set<number>()
    const result: ActivityLog[] = []
    for (const item of list) {
      if (seen.has(item.id)) continue
      seen.add(item.id)
      result.push(item)
    }
    return result
  }

  async function loadActivities(): Promise<void> {
    const teamId = teamStore.currentTeam?.id
    if (!teamId) return
    activitiesLoading.value = true
    try {
      const res = await boardApi.listActivities({ teamId, limit: 20 })
      activities.value = mergeActivities(res.items)
      hasMoreActivities.value = res.hasMore
    } catch {
      toast.error('活动流加载失败')
    } finally {
      activitiesLoading.value = false
    }
  }

  async function loadMoreActivities(): Promise<void> {
    if (!hasMoreActivities.value || activitiesLoading.value) return
    const teamId = teamStore.currentTeam?.id
    if (!teamId) return
    const last = activities.value[activities.value.length - 1]
    activitiesLoading.value = true
    try {
      const res = await boardApi.listActivities({
        teamId,
        limit: 20,
        beforeId: last?.id,
      })
      activities.value = mergeActivities([...activities.value, ...res.items])
      hasMoreActivities.value = res.hasMore
    } catch {
      toast.error('活动流加载失败')
    } finally {
      activitiesLoading.value = false
    }
  }

  async function createTask(data: CreateTaskInput): Promise<BoardTask> {
    const task = await boardApi.createTask({ ...data, projectId: projectId.value })
    upsertTask(task)
    return task
  }

  async function updateTask(id: number, data: UpdateBoardTaskPayload): Promise<BoardTask> {
    const task = await boardApi.updateTask(id, data)
    upsertTask(task)
    return task
  }

  async function deleteTask(id: number): Promise<void> {
    await boardApi.deleteTask(id)
    removeTaskById(id)
  }

  /** 用服务端返回的最新任务替换本地数据（详情抽屉保存后同步看板） */
  function applyTask(task: BoardTask): void {
    upsertTask(task)
  }

  /**
   * 本地快照：Vue 的响应式数组可能包含 Proxy，structuredClone 无法直接克隆，
   * 先对每个任务取 toRaw 再整体深拷贝。
   */
  function snapshotColumns(): BoardGroup {
    return structuredClone({
      todo: columns.value.todo.map((task) => toRaw(task)),
      in_progress: columns.value.in_progress.map((task) => toRaw(task)),
      review: columns.value.review.map((task) => toRaw(task)),
      done: columns.value.done.map((task) => toRaw(task)),
    })
  }

  /**
   * 在拖拽开始时保存快照。
   * vue-draggable-plus 在 @end 前已经改写了 v-model 数组，若等到 moveTask 再拍，
   * 快照本身就是“移动后”状态，回滚无效。
   */
  function captureSnapshot(): void {
    startSnapshot = snapshotColumns()
  }

  /** 目标列排除自身后取前后邻居计算本地 position，间隙不足时交给服务端重排 */
  function localPosition(target: BoardTask[], index: number): number {
    const prev = target[index - 1]
    const next = target[index]
    if (!prev && !next) return 1000
    if (!prev) return (next?.position ?? 1000) - 1000
    if (!next) return prev.position + 1000
    if (next.position - prev.position <= 1) return prev.position + 1
    return Math.floor((prev.position + next.position) / 2)
  }

  /**
   * 乐观拖拽：先本地迁移并计算 position，再提交 move。
   * newPosition 传目标列 0 基索引；服务端校验 oldStatus/oldPosition 防止覆盖他人操作。
   */
  async function moveTask(task: BoardTask, newStatus: BoardStatus, newIndex: number): Promise<void> {
    const oldStatus = task.status
    const oldPosition = task.position
    // 拖拽场景使用 @start 保存的快照；无拖拽的程序化移动现场快照仍处于移动前
    const snapshot = startSnapshot ?? snapshotColumns()
    startSnapshot = null

    removeTaskById(task.id)
    task.status = newStatus
    const target = columns.value[newStatus]
    const index = Math.min(Math.max(newIndex, 0), target.length)
    task.position = localPosition(target, index)
    target.splice(index, 0, task)

    try {
      const result = await boardApi.moveTask(task.id, {
        oldStatus,
        oldPosition,
        newStatus,
        newPosition: index,
      })
      upsertTask(result.task)
      if (result.rebalanced) {
        await load()
      }
    } catch (e) {
      columns.value = snapshot
      toast.error(e instanceof Error ? e.message : '任务已被其他成员移动，请刷新后重试')
      await load()
    }
  }

  function handleMessage(raw: string): void {
    let message: BoardSocketMessage
    try {
      message = JSON.parse(raw) as BoardSocketMessage
    } catch {
      return
    }
    if (!message || typeof message.type !== 'string') return

    // 活动流对所有消息都追加，包括自己触发的操作
    if (message.activity) prependActivity(message.activity)

    // 仅任务状态变更需要跳过自己触发的事件（乐观更新已处理），
    // comment_added 等消息即使由自己触发也必须应用，避免评论数不同步。
    const currentUserId = userStore.userInfo?.userId ?? null
    const isOwnActor = message.actorId != null && message.actorId === currentUserId

    switch (message.type) {
      case 'mention': {
        const data = message.data as { taskId?: number; title?: string } | undefined
        const title = data?.title || (data?.taskId ? findTask(data.taskId)?.title : undefined)
        const actor = members.value.find((member) => member.userId === message.actorId)
        const actorName = actor?.nickname || actor?.email || '团队成员'
        toast.info(title ? `${actorName} 在任务「${title}」中提到了你` : `${actorName} 提到了你`)
        break
      }
      case 'comment_added': {
        const comment = message.data as BoardComment | undefined
        if (comment) {
          const task = findTask(comment.taskId)
          if (task) task.commentCount += 1
        }
        break
      }
      case 'task_created':
      case 'task_updated':
      case 'task_moved': {
        if (isOwnActor) break
        const task = message.data as BoardTask | undefined
        if (task) upsertTask(task)
        break
      }
      case 'task_deleted': {
        if (isOwnActor) break
        const data = message.data as { taskId?: number } | undefined
        const id = data?.taskId ?? message.activity?.entityId
        if (typeof id === 'number') removeTaskById(id)
        break
      }
      default:
        break
    }
  }

  function connect(pid: number): void {
    disconnect()
    const token = localStorage.getItem('marketai_token')
    if (!token) return
    const protocol = location.protocol === 'https:' ? 'wss' : 'ws'
    const url = `${protocol}://${location.host}/ws/board/${pid}?token=${encodeURIComponent(token)}`
    const { data, close } = useWebSocket<string>(url, {
      immediate: true,
      autoReconnect: { retries: 20, delay: 3000 },
    })
    closeSocket = close
    stopWatch = watch(data, (value) => {
      if (value) handleMessage(value)
    })
  }

  function disconnect(): void {
    stopWatch?.()
    stopWatch = null
    closeSocket?.()
    closeSocket = null
  }

  return {
    columns,
    members,
    activities,
    loading,
    activitiesLoading,
    hasMoreActivities,
    load,
    loadMembers,
    loadActivities,
    loadMoreActivities,
    createTask,
    updateTask,
    deleteTask,
    applyTask,
    moveTask,
    connect,
    disconnect,
    findTask,
    captureSnapshot,
  }
}
