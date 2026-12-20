export type DataSourceCategory = 'search' | 'social' | 'review' | 'custom'
export type DataSourceStatus = 'healthy' | 'warning' | 'error' | 'disabled'
export type CrawlMode = 'live' | 'hybrid' | 'api_key' | 'upload'

export interface DataSourceItem {
  id: number
  code: string
  name: string
  category: DataSourceCategory
  description: string
  metricType: string
  crawlMode: CrawlMode
  configFields: string[]
  defaultConfidence: number
  enabled: boolean
  syncIntervalHours: number
  config: Record<string, unknown>
  status: DataSourceStatus
  consecutiveFailures: number
  lastHealthCheckAt: string | null
  lastSyncAt: string | null
  userOverride: boolean
}

export interface SourcePerStat {
  name: string
  status: DataSourceStatus
  syncCount: number
  successCount: number
  recordsCount: number
}

export interface SourceStats {
  totalSyncToday: number
  successToday: number
  failedToday: number
  recordsToday: number
  errorSources: number
  perSource: Record<string, SourcePerStat>
}

export interface DataSyncLogItem {
  id: number
  sourceId: number
  projectId: number | null
  syncType: 'scheduled' | 'manual' | 'triggered' | string
  status: 'success' | 'failed' | 'partial' | string
  recordsCount: number
  errorMessage: string | null
  durationMs: number
  startedAt: string
  completedAt: string | null
}

export interface UpdateDataSourcePayload {
  enabled?: boolean
  syncIntervalHours?: number
  config?: Record<string, unknown>
  scope?: 'user' | 'platform'
}

export interface TriggerSyncPayload {
  projectId: number
  keywords?: string[]
}

export interface CrawlPreviewPoint {
  keyword: string
  source: string
  metricType: string
  value: number
  dataDate: string
  confidence?: number
  rawData?: Record<string, unknown>
}

export interface CrawlPreviewResult {
  sourceCode: string
  sourceName: string
  keyword: string
  crawlMode: string
  success: boolean
  durationMs: number
  count: number
  points: CrawlPreviewPoint[]
  errorMessage?: string
}

export interface CsvImportResult {
  projectId: number
  importedCount: number
  skippedCount: number
  warnings: string[]
}

export interface SyncProgressEvent {
  phase: 'start' | 'progress' | 'source-done' | 'done' | 'error' | string
  sourceCode?: string
  projectId?: number
  keyword?: string
  progress?: number
  recordsCount?: number
  message?: string
  timestamp?: string
}
