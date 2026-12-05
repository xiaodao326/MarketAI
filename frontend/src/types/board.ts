// 看板模块类型：与后端 BoardTaskVO / BoardCommentVO / ActivityLogVO 对齐
export type BoardStatus = 'todo' | 'in_progress' | 'review' | 'done'
export type BoardCategory = 'research' | 'competitor' | 'persona' | 'strategy' | 'report' | 'tech' | 'custom'
export type BoardPriority = 'low' | 'normal' | 'high' | 'urgent'

export interface BoardUser {
  id: number
  nickname: string | null
  avatarUrl: string | null
}

export interface BoardTask {
  id: number
  projectId: number
  parentTaskId: number | null
  title: string
  description: string | null
  status: BoardStatus
  category: BoardCategory
  priority: BoardPriority
  assignee: BoardUser | null
  createdBy: BoardUser | null
  dueDate: string | null
  position: number
  aiAssisted: boolean
  relatedReportId: number | null
  relatedPersonaId: number | null
  relatedCompetitorId: number | null
  completedAt: string | null
  createdAt: string
  updatedAt: string
  commentCount: number
  subtaskCount: number
}

/** 按状态分组的看板任务 */
export type BoardGroup = Record<BoardStatus, BoardTask[]>

export interface BoardComment {
  id: number
  taskId: number
  author: BoardUser
  content: string
  mentionedUsers: BoardUser[]
  createdAt: string
  updatedAt: string
}

export interface ActivityLog {
  id: number
  teamId: number
  actorId: number | null
  actor: BoardUser | null
  actorType: 'user' | 'ai' | 'system'
  action: string
  entityType: string
  entityId: number
  metadata: Record<string, unknown>
  createdAt: string
}

export interface MoveTaskRequest {
  newStatus: BoardStatus
  newPosition: number
  oldStatus: BoardStatus
  oldPosition: number
}

export interface MoveTaskResult {
  task: BoardTask
  rebalanced: boolean
}
