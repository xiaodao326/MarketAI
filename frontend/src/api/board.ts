import { v2del, v2get, v2post, v2put } from './request'
import type {
  ActivityLog,
  BoardCategory,
  BoardComment,
  BoardGroup,
  BoardPriority,
  BoardStatus,
  BoardTask,
  MoveTaskRequest,
  MoveTaskResult,
} from '@/types/board'

/** 创建任务请求：projectId 由 useBoard 注入，弹层只需提供业务字段 */
export interface CreateBoardTaskPayload {
  projectId: number
  title: string
  description?: string | null
  status?: BoardStatus
  category?: BoardCategory
  priority?: BoardPriority
  assigneeId?: number | null
  dueDate?: string | null
  aiAssisted?: boolean
  parentTaskId?: number | null
  relatedReportId?: number | null
  relatedPersonaId?: number | null
  relatedCompetitorId?: number | null
}

/** 弹层创建任务的入参（不含 projectId） */
export type CreateTaskInput = Omit<CreateBoardTaskPayload, 'projectId'>

/** 全量更新请求：可空字段传 null 表示清空 */
export interface UpdateBoardTaskPayload {
  title: string
  description: string | null
  status: BoardStatus
  category: BoardCategory
  priority: BoardPriority
  assigneeId: number | null
  dueDate: string | null
  aiAssisted: boolean
  parentTaskId?: number | null
  relatedReportId?: number | null
  relatedPersonaId?: number | null
  relatedCompetitorId?: number | null
}

export interface ListActivitiesParams {
  teamId: number
  limit?: number
  beforeId?: number
  entityType?: string
  entityId?: number
}

export interface ActivityPage {
  items: ActivityLog[]
  hasMore: boolean
}

const BASE = '/board'

export const boardApi = {
  listTasks(projectId: number) {
    return v2get<BoardGroup>(`${BASE}/tasks`, { projectId })
  },
  createTask(data: CreateBoardTaskPayload) {
    return v2post<BoardTask>(`${BASE}/tasks`, data)
  },
  updateTask(id: number, data: UpdateBoardTaskPayload) {
    return v2put<BoardTask>(`${BASE}/tasks/${id}`, data)
  },
  moveTask(id: number, data: MoveTaskRequest) {
    return v2put<MoveTaskResult>(`${BASE}/tasks/${id}/move`, data)
  },
  deleteTask(id: number) {
    return v2del<void>(`${BASE}/tasks/${id}`)
  },
  listComments(taskId: number) {
    return v2get<BoardComment[]>(`${BASE}/tasks/${taskId}/comments`)
  },
  createComment(taskId: number, data: { content: string }) {
    return v2post<BoardComment>(`${BASE}/tasks/${taskId}/comments`, data)
  },
  listActivities(params: ListActivitiesParams) {
    return v2get<ActivityPage>('/activities', {
      teamId: params.teamId,
      limit: params.limit,
      beforeId: params.beforeId,
      entityType: params.entityType,
      entityId: params.entityId,
    })
  },
}
