import request, { post } from './request'
import type { ApiResponse } from '@/types'
import type {
  CrawlPreviewResult,
  CsvImportResult,
  DataSourceItem,
  DataSyncLogItem,
  SourceStats,
  TriggerSyncPayload,
  UpdateDataSourcePayload,
} from '@/types/datasource'

/**
 * 多数据源与爬虫管理 API (/api/v2/datasources + /api/v1/datasource)
 * 为什么覆盖 baseURL 为 '/api/v2': 全局 request 实例默认指向 /api/v1
 */
const V2 = { baseURL: '/api/v2' }

async function getV2<T>(url: string, params?: Record<string, unknown>): Promise<T> {
  const res = await request.get<ApiResponse<T>>(url, { ...V2, params })
  return res.data.data
}

async function postV2<T>(url: string, data?: unknown, params?: Record<string, unknown>): Promise<T> {
  const res = await request.post<ApiResponse<T>>(url, data, { ...V2, params })
  return res.data.data
}

async function putV2<T>(url: string, data?: unknown): Promise<T> {
  const res = await request.put<ApiResponse<T>>(url, data, V2)
  return res.data.data
}

export const datasourceApi = {
  /** 获取当前用户视角的数据源列表 (合并平台默认 + 用户覆盖) */
  listMy(): Promise<DataSourceItem[]> {
    return getV2<DataSourceItem[]>('/datasources/my')
  },

  /** 获取平台级全部数据源 */
  listAll(): Promise<DataSourceItem[]> {
    return getV2<DataSourceItem[]>('/datasources')
  },

  /** 更新单个数据源配置 */
  updateConfig(code: string, payload: UpdateDataSourcePayload): Promise<DataSourceItem> {
    return putV2<DataSourceItem>(`/datasources/${encodeURIComponent(code)}/config`, payload)
  },

  /** 启用或禁用单个数据源 */
  setEnabled(code: string, enabled: boolean, scope: 'user' | 'platform' = 'platform'): Promise<DataSourceItem> {
    return postV2<DataSourceItem>(`/datasources/${encodeURIComponent(code)}/enable`, undefined, { enabled, scope })
  },

  /** 测试单个数据源连通性 */
  testConnectivity(code: string): Promise<{ code: string; healthy: boolean }> {
    return postV2<{ code: string; healthy: boolean }>(`/datasources/${encodeURIComponent(code)}/test`)
  },

  /** 手动触发单源异步同步 */
  triggerSync(code: string, payload: TriggerSyncPayload): Promise<{ code: string; projectId: number; queuedKeywords: number; message: string }> {
    return postV2(`/datasources/${encodeURIComponent(code)}/sync`, payload)
  },

  /** 触发指定项目的全源爬虫采集 (v1 接口) */
  collectForProject(projectId: number): Promise<string> {
    return post<string>(`/datasource/collect/${projectId}`)
  },

  /** 单源单关键词实时试抓 (不入库, 直接返回结果与原始证据) */
  previewCrawl(code: string, keyword: string, days = 7): Promise<CrawlPreviewResult> {
    return request
      .post<ApiResponse<CrawlPreviewResult>>(
        `/datasources/${encodeURIComponent(code)}/preview`,
        { keyword, days },
        { ...V2, timeout: 30000 },
      )
      .then((res) => res.data.data)
  },

  /** 上传 CSV 导入自定义趋势数据 */
  importCsv(projectId: number, file: File): Promise<CsvImportResult> {
    const form = new FormData()
    form.append('file', file)
    return request
      .post<ApiResponse<CsvImportResult>>('/datasources/custom_upload/import', form, {
        ...V2,
        params: { projectId },
        headers: { 'Content-Type': 'multipart/form-data' },
        timeout: 30000,
      })
      .then((res) => res.data.data)
  },

  /** 下载 CSV 模板 */
  async downloadTemplate(): Promise<void> {
    const res = await request.get<Blob>('/datasources/custom_upload/template', {
      ...V2,
      responseType: 'blob',
    })
    const url = URL.createObjectURL(res.data)
    const a = document.createElement('a')
    a.href = url
    a.download = 'marketai-trend-template.csv'
    a.click()
    URL.revokeObjectURL(url)
  },

  /** 获取同步日志 */
  getSyncLogs(params?: { code?: string; page?: number; size?: number }): Promise<DataSyncLogItem[]> {
    return getV2<DataSyncLogItem[]>('/datasources/sync-logs', params)
  },

  /** 获取今日采集统计 */
  getStats(): Promise<SourceStats> {
    return getV2<SourceStats>('/datasources/stats')
  },
}
