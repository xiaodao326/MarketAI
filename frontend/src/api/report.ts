import { get, post, put } from './request'
import type { PageResult } from '@/types'
import type { Report, ReportSummary, ReportTemplate, UpdateReportPayload } from '@/types/report'

const BASE = '/reports'

export const reportApi = {
  list(params: {
    page?: number
    size?: number
    projectId?: number
    status?: string
    keyword?: string
    templateCode?: string
  }) {
    return get<PageResult<ReportSummary>>(BASE, params as Record<string, unknown>)
  },
  create(data: { projectId: number; title: string; templateCode?: string | null }) {
    return post<Report>(BASE, data)
  },
  detail(id: number) {
    return get<Report>(`${BASE}/${id}`)
  },
  update(id: number, data: UpdateReportPayload) {
    return put<Report>(`${BASE}/${id}`, data)
  },
}

export const templateApi = {
  list() {
    return get<ReportTemplate[]>('/report-templates')
  },
}
