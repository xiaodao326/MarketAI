/**
 * 数据源管理相关类型（Phase 2.2）
 * 字段与后端 /api/v2/datasources 的 VO 保持一致，修改时需同步后端。
 */

export type DataSourceCategory = 'search' | 'social' | 'review' | 'custom'

export type DataSourceStatus = 'healthy' | 'warning' | 'error' | 'disabled'

export interface ConfigField {
  key: string
  label: string
  type: 'text' | 'password' | 'number' | 'switch'
  placeholder?: string
  min?: number
  max?: number
  sensitive?: boolean
  description?: string
}

export interface DataSource {
  id: number
  code: string
  name: string
  category: DataSourceCategory
  enabled: boolean
  syncIntervalHours: number
  status: DataSourceStatus
  lastHealthCheckAt: string | null
  lastSyncAt: string | null
  config: Record<string, unknown>
  connectorAvailable: boolean
  configSchema: ConfigField[]
}

export interface SourceStatsItem {
  code: string
  status: DataSourceStatus
  lastSyncAt: string | null
  todaySyncs: number
  todayRecords: number
  avgConfidence: number | string
}

export interface DataSourceStats {
  enabledSourceCount: number
  errorSourceCount: number
  today: { syncs: number; success: number; failed: number; records: number }
  last7Days: { successRate: number; records: number; avgConfidence: number | string }
  sources: SourceStatsItem[]
}

export interface SyncLog {
  id: number
  sourceId: number
  sourceCode?: string | null
  projectId: number | null
  syncType: string
  status: 'success' | 'failed' | 'partial'
  recordsCount: number
  errorMessage: string | null
  durationMs: number
  startedAt: string
  completedAt: string
}

export interface TestResult {
  healthy: boolean
  latencyMs: number
  message: string
}

/** 当前用户视角的数据源配置（customConfig 已脱敏） */
export interface UserDataSource {
  code: string
  name: string
  category: DataSourceCategory
  enabled: boolean
  userEnabled: boolean
  hasCustomConfig: boolean
  customConfig: Record<string, unknown> | null
  effectiveEnabled: boolean
}

export interface CustomParseResult {
  fileType: string
  columns: string[]
  preview: Record<string, string>[]
  totalRows: number
}

export interface CustomUploadResult {
  totalRows: number
  importedRows: number
  skippedRows: number
  invalidRows: number
  errors: { row: number; message: string }[]
}

export interface CrawlPreviewPoint {
  keyword: string
  source: string
  metricType: string
  value: number | string
  dataDate: string
  confidence?: number | string | null
  rawData?: string | Record<string, unknown> | null
}

export interface CrawlPreviewResult {
  sourceCode: string
  sourceName: string
  keyword: string
  success: boolean
  durationMs: number
  count: number
  points: CrawlPreviewPoint[]
  errorMessage?: string | null
}
