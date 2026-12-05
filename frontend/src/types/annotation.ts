// 报告批注类型：与后端 AnnotationVO / AnnotationCommentVO 等对齐

/** 高亮类型：讨论（黄）/ 提示（蓝） */
export type HighlightType = 'discussion' | 'info'

/** 批注状态 */
export type AnnotationStatus = 'open' | 'resolved' | 'converted_to_task'

/** 批注列表过滤 */
export type AnnotationFilter = 'all' | 'open' | 'resolved'

/** 批注作者 / 提及用户 / 解决人 */
export interface AnnotationUser {
  id: number
  nickname: string | null
  avatarUrl: string | null
}

/** 相对 block 文本的字符偏移 + 文本指纹 + 前后上下文 */
export interface AnnotationSelection {
  startOffset: number
  endOffset: number
  text: string
  /** 选中文本之前的上下文，最多 32 字符 */
  prefix?: string
  /** 选中文本之后的上下文，最多 32 字符 */
  suffix?: string
}

/** 批注评论 */
export interface AnnotationComment {
  id: number
  annotationId: number
  author: AnnotationUser
  /** Markdown 原文 */
  content: string
  mentionedUsers: AnnotationUser[]
  aiGenerated: boolean
  createdAt: string
  updatedAt: string
}

/** 批注（含评论线程） */
export interface Annotation {
  id: number
  reportId: number
  userId: number
  author: AnnotationUser
  blockId: string
  selection: AnnotationSelection
  highlightType: HighlightType
  status: AnnotationStatus
  resolvedBy: AnnotationUser | null
  resolvedAt: string | null
  createdAt: string
  updatedAt: string
  comments: AnnotationComment[]
}

/** 创建批注请求体 */
export interface CreateAnnotationPayload {
  blockId: string
  selection: AnnotationSelection
  highlightType?: HighlightType
  /** 可选的首条评论，Markdown 原文 */
  initialComment?: string
}

/** AI 建议生成响应 */
export interface AiSuggestion {
  suggestion: string
  modifiedBlockContent: string
  comment: AnnotationComment
}

/** 应用 AI 建议响应 */
export interface ApplySuggestionResult {
  blockId: string
  version: number
  annotation: Annotation
}

/** 批注转看板任务响应 */
export interface ConvertTaskResult {
  taskId: number
  annotation: Annotation
}
