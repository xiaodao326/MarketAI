import { get, post, put, publicGet, v2del, v2get, v2post, v2put } from './request'
import type { PageResult } from '@/types'
import type {
  ExportFormat,
  ExportOptions,
  ExportTask,
  Report,
  ReportSummary,
  ReportTemplate,
  ShareAccessLog,
  ShareRender,
  ShareSettings,
  UpdateReportPayload,
} from '@/types/report'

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

  // —— 导出（v2）：创建异步任务、查询进度 ——
  exportReport(id: number, data: { format: ExportFormat; options?: ExportOptions }) {
    return v2post<ExportTask>(`${BASE}/${id}/export`, data)
  },
  getExportTask(id: number, taskId: number) {
    return v2get<ExportTask>(`${BASE}/${id}/exports/${taskId}`)
  },

  // —— 分享（v2）：管理链接与访问日志 ——
  createShare(id: number, data?: { permission?: 'view'; password?: string | null }) {
    return v2post<ShareSettings>(`${BASE}/${id}/share`, data)
  },
  updateShare(id: number, data: { permission?: 'view'; password?: string | null }) {
    return v2put<ShareSettings>(`${BASE}/${id}/share`, data)
  },
  deleteShare(id: number) {
    return v2del<void>(`${BASE}/${id}/share`)
  },
  getShare(token: string, password?: string) {
    return publicGet<ShareRender>(
      `/share/${encodeURIComponent(token)}`,
      undefined,
      password ? { 'X-Share-Password': password } : undefined,
    )
  },
  listShareLogs(id: number, page = 1, size = 10) {
    return v2get<PageResult<ShareAccessLog>>(`${BASE}/${id}/share/access-logs`, { page, size })
  },
}

export const templateApi = {
  list() {
    return get<ReportTemplate[]>('/report-templates')
  },
}
