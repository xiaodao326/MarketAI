import { v2del, v2get, v2post, v2put } from './request'
import type {
  AiSuggestion,
  Annotation,
  AnnotationComment,
  AnnotationStatus,
  ApplySuggestionResult,
  ConvertTaskResult,
  CreateAnnotationPayload,
} from '@/types/annotation'

const BASE = '/annotations'

/** 报告批注接口（v2） */
export const annotationApi = {
  list(reportId: number) {
    return v2get<Annotation[]>(`/reports/${reportId}/annotations`)
  },
  create(reportId: number, data: CreateAnnotationPayload) {
    return v2post<Annotation>(`/reports/${reportId}/annotations`, data)
  },
  update(id: number, data: { status: AnnotationStatus }) {
    return v2put<Annotation>(`${BASE}/${id}`, data)
  },
  remove(id: number) {
    return v2del<void>(`${BASE}/${id}`)
  },
  resolve(id: number) {
    return v2post<Annotation>(`${BASE}/${id}/resolve`)
  },
  addComment(id: number, data: { content: string }) {
    return v2post<AnnotationComment>(`${BASE}/${id}/comments`, data)
  },
  updateComment(id: number, commentId: number, data: { content: string }) {
    return v2put<AnnotationComment>(`${BASE}/${id}/comments/${commentId}`, data)
  },
  deleteComment(id: number, commentId: number) {
    return v2del<void>(`${BASE}/${id}/comments/${commentId}`)
  },
  aiSuggest(id: number) {
    return v2post<AiSuggestion>(`${BASE}/${id}/ai-suggest`)
  },
  applyAi(id: number) {
    return v2post<ApplySuggestionResult>(`${BASE}/${id}/apply-ai-suggestion`)
  },
  convertToTask(id: number) {
    return v2post<ConvertTaskResult>(`${BASE}/${id}/convert-to-task`)
  },
}
