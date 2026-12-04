// 报告模块类型：与后端 ReportVO / ReportTemplateVO 对齐
export type ReportBlockType =
  | 'cover'
  | 'score'
  | 'trend_chart'
  | 'bar_chart'
  | 'pie_chart'
  | 'radar'
  | 'table'
  | 'persona'
  | 'pain_points'
  | 'opportunity_grid'
  | 'ai_insight'
  | 'rich_text'
  | 'page_break'

export interface ReportBlock {
  id: string
  type: ReportBlockType
  order: number
  config: Record<string, unknown>
  data: Record<string, unknown>
}

export interface CoverConfig {
  subtitle?: string
  brandLogo?: string
  brandColor?: string
}

export interface ReportSettings {
  showDataSources?: boolean
  showCharts?: boolean
  showLogo?: boolean
}

export interface Report {
  id: number
  userId: number
  projectId: number
  title: string
  templateCode: string | null
  description: string | null
  coverConfig: CoverConfig
  blocks: ReportBlock[]
  settings: ReportSettings
  status: 'draft' | 'published' | 'archived'
  shareToken: string | null
  sharePermission: string
  hasSharePassword: boolean
  version: number
  createdAt: string
  updatedAt: string
}

export interface ReportSummary {
  id: number
  userId: number
  projectId: number
  title: string
  description: string | null
  templateCode: string | null
  status: 'draft' | 'published' | 'archived'
  version: number
  createdAt: string
  updatedAt: string
}

export interface ReportTemplate {
  id: number
  code: string
  name: string
  description: string | null
  pageCount: number
  defaultBlocks: ReportBlock[]
  thumbnailUrl: string | null
  isPremium: boolean
  createdAt: string
  updatedAt: string
}

export interface UpdateReportPayload {
  title?: string
  templateCode?: string | null
  description?: string | null
  coverConfig?: CoverConfig
  blocks?: ReportBlock[]
  settings?: ReportSettings
}
