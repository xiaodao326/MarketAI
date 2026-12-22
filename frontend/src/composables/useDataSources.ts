import { ref } from 'vue'
import { post, v2get, v2post, v2put, v2upload } from '@/api/request'
import { SOURCE_META } from '@/utils/datasourceMeta'
import type { PageResult } from '@/types'
import type {
  CrawlPreviewResult,
  CustomParseResult,
  CustomUploadResult,
  DataSource,
  DataSourceStats,
  SyncLog,
  TestResult,
} from '@/types/datasource'

/**
 * 数据源管理组合式函数
 *
 * 封装 /api/v2/datasources 的查询与操作，供数据源管理页面及子组件调用。
 * 后端 VO 不包含 configSchema（属于前端 UI 关注点），因此加载与更新时
 * 统一从 SOURCE_META 补齐；未知 code 回退为空数组。
 */
export function useDataSources() {
  const sources = ref<DataSource[]>([])
  const stats = ref<DataSourceStats | null>(null)
  const logs = ref<SyncLog[]>([])
  const loading = ref(false)

  // 为单个数据源补齐配置表单 schema
  function withSchema(source: DataSource): DataSource {
    return {
      ...source,
      configSchema: SOURCE_META[source.code]?.configSchema ?? [],
    }
  }

  // 用最新数据替换本地同 code 的数据源，保留已有列表顺序
  function replaceSource(updated: DataSource): void {
    const merged = withSchema(updated)
    const index = sources.value.findIndex((s) => s.code === merged.code)
    if (index >= 0) {
      sources.value[index] = merged
    } else {
      sources.value.push(merged)
    }
  }

  // 并行加载数据源、统计与初始同步日志
  async function loadAll(): Promise<void> {
    loading.value = true
    try {
      const [sourceList, statsData, logPage] = await Promise.all([
        v2get<DataSource[]>('/datasources'),
        v2get<DataSourceStats>('/datasources/stats'),
        v2get<PageResult<SyncLog>>('/datasources/sync-logs', { page: 1, size: 50 }),
      ])
      sources.value = sourceList.map(withSchema)
      stats.value = statsData
      logs.value = logPage.records
    } finally {
      loading.value = false
    }
  }

  // 更新全局配置与同步间隔
  async function updateConfig(
    code: string,
    config: Record<string, unknown>,
    syncIntervalHours: number,
  ): Promise<DataSource> {
    const updated = await v2put<DataSource>(`/datasources/${code}/config`, {
      config,
      syncIntervalHours,
    })
    replaceSource(updated)
    return withSchema(updated)
  }

  // 测试连通性，返回健康状态与耗时
  async function testConnection(code: string): Promise<TestResult> {
    return v2post<TestResult>(`/datasources/${encodeURIComponent(code)}/test`)
  }

  // 单源单关键词实时试抓（不入库，用于核验爬虫抓取结果与原始证据）
  async function previewCrawl(
    code: string,
    keyword: string,
    days = 7,
  ): Promise<CrawlPreviewResult> {
    return v2post<CrawlPreviewResult>(
      `/datasources/${encodeURIComponent(code)}/preview`,
      { keyword, days },
      { timeout: 30000 },
    )
  }

  // 启用/禁用数据源
  async function toggleSource(code: string, enabled: boolean): Promise<DataSource> {
    const updated = await v2post<DataSource>(`/datasources/${code}/enable`, { enabled })
    replaceSource(updated)
    return withSchema(updated)
  }

  // 手动触发同步（不带 projectId，即管理员全量同步）
  async function triggerSync(code: string): Promise<string> {
    return v2post<string>(`/datasources/${encodeURIComponent(code)}/sync`)
  }

  // 一键触发指定项目的全源爬虫采集（v1 接口，校验当前团队 editor+ 权限）
  async function collectProjectAll(projectId: number): Promise<string> {
    return post<string>(`/datasource/collect/${projectId}`)
  }

  // 拉取同步日志并刷新本地列表
  async function fetchLogs(size = 50): Promise<SyncLog[]> {
    const page = await v2get<PageResult<SyncLog>>('/datasources/sync-logs', { page: 1, size })
    logs.value = page.records
    return page.records
  }

  // 解析上传文件，返回列名、预览与总行数（不写库）
  async function parseUpload(file: File): Promise<CustomParseResult> {
    const formData = new FormData()
    formData.append('file', file)
    return v2upload<CustomParseResult>('/datasources/custom/parse', formData)
  }

  // 按列映射导入自定义数据到指定项目
  async function uploadCustom(
    projectId: number,
    file: File,
    mapping: Record<string, string>,
    onProgress?: (percent: number) => void,
  ): Promise<CustomUploadResult> {
    const formData = new FormData()
    formData.append('file', file)
    formData.append('projectId', String(projectId))
    formData.append('columnMapping', JSON.stringify(mapping))
    return v2upload<CustomUploadResult>('/datasources/custom/upload', formData, onProgress)
  }

  return {
    sources,
    stats,
    logs,
    loading,
    loadAll,
    updateConfig,
    testConnection,
    previewCrawl,
    toggleSource,
    triggerSync,
    collectProjectAll,
    fetchLogs,
    parseUpload,
    uploadCustom,
  }
}
