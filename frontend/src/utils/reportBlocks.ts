/**
 * 报告 block 注册表与工具函数
 * 13 种 block 的元数据、默认 config、稳定示例数据与 id/order 工具集中维护。
 */
import {
  ChartBarIcon,
  ChartPieIcon,
  ExclamationTriangleIcon,
  PencilSquareIcon,
  PhotoIcon,
  PresentationChartLineIcon,
  ScissorsIcon,
  SignalIcon,
  SparklesIcon,
  Squares2X2Icon,
  TableCellsIcon,
  TrophyIcon,
  UserGroupIcon,
} from '@heroicons/vue/24/outline'
import type { Component } from 'vue'
import type { ReportBlock, ReportBlockType } from '@/types/report'

export interface BlockDefinition {
  type: ReportBlockType
  label: string
  description: string
  icon: Component
  defaultConfig: Record<string, unknown>
}

/** 13 种 block 的默认配置，严格对应设计文档第 7 节 */
export const BLOCK_DEFINITIONS: Record<ReportBlockType, BlockDefinition> = {
  cover: {
    type: 'cover',
    label: '封面',
    description: '报告标题、副标题与品牌封面',
    icon: PhotoIcon,
    defaultConfig: { subtitle: '' },
  },
  score: {
    type: 'score',
    label: '综合评分',
    description: '展示市场综合得分与分项',
    icon: TrophyIcon,
    defaultConfig: {},
  },
  trend_chart: {
    type: 'trend_chart',
    label: '趋势图',
    description: '按时间展示指标变化趋势',
    icon: PresentationChartLineIcon,
    defaultConfig: { metrics: ['search', 'social'], timeRange: '30d', chartType: 'line' },
  },
  bar_chart: {
    type: 'bar_chart',
    label: '柱状图',
    description: '对比不同指标的数值',
    icon: ChartBarIcon,
    defaultConfig: { metrics: ['search'], timeRange: '30d' },
  },
  pie_chart: {
    type: 'pie_chart',
    label: '饼图',
    description: '展示指标占比结构',
    icon: ChartPieIcon,
    defaultConfig: { metric: 'social', timeRange: '30d' },
  },
  radar: {
    type: 'radar',
    label: '雷达图',
    description: '多维指标对比',
    icon: SignalIcon,
    defaultConfig: { metrics: ['search', 'social', 'sentiment'] },
  },
  table: {
    type: 'table',
    label: '数据表格',
    description: '结构化数据表格',
    icon: TableCellsIcon,
    defaultConfig: { columns: ['指标', '数值', '变化'] },
  },
  persona: {
    type: 'persona',
    label: '用户画像',
    description: '目标用户画像卡片',
    icon: UserGroupIcon,
    defaultConfig: {},
  },
  pain_points: {
    type: 'pain_points',
    label: '用户痛点',
    description: '用户痛点与严重程度',
    icon: ExclamationTriangleIcon,
    defaultConfig: {},
  },
  opportunity_grid: {
    type: 'opportunity_grid',
    label: '机会矩阵',
    description: '影响与成本的二维矩阵',
    icon: Squares2X2Icon,
    defaultConfig: {},
  },
  ai_insight: {
    type: 'ai_insight',
    label: 'AI 洞察',
    description: '展示 AI 生成的市场洞察',
    icon: SparklesIcon,
    defaultConfig: { content: '', autoRefresh: false },
  },
  rich_text: {
    type: 'rich_text',
    label: '富文本',
    description: '自由编排的图文内容',
    icon: PencilSquareIcon,
    defaultConfig: { html: '<p></p>' },
  },
  page_break: {
    type: 'page_break',
    label: '分页',
    description: '标记导出时的分页位置',
    icon: ScissorsIcon,
    defaultConfig: {},
  },
}

/** 面板展示顺序 */
const BLOCK_TYPE_ORDER: ReportBlockType[] = [
  'cover',
  'score',
  'trend_chart',
  'bar_chart',
  'pie_chart',
  'radar',
  'table',
  'persona',
  'pain_points',
  'opportunity_grid',
  'ai_insight',
  'rich_text',
  'page_break',
]

export const BLOCK_LIST: BlockDefinition[] = BLOCK_TYPE_ORDER.map(
  (type) => BLOCK_DEFINITIONS[type],
)

/** 内置报告模板编码到中文名 */
export const REPORT_TEMPLATE_NAMES: Record<string, string> = {
  full_analysis: '完整市场分析',
  investor_brief: '投资人简报',
  competitor_quickview: '竞品速览',
}

const METRIC_LABELS: Record<string, string> = {
  search: '搜索指数',
  social: '社交热度',
  sentiment: '情感倾向',
}

const CHART_CATEGORIES = ['第 1 天', '第 2 天', '第 3 天', '第 4 天', '第 5 天', '第 6 天', '第 7 天']

/** 生成 block 唯一 id；crypto.randomUUID 在非安全上下文不可用时回退时间戳随机串 */
function generateBlockId(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return `block_${crypto.randomUUID()}`
  }
  return `block_${Date.now().toString(36)}_${Math.random().toString(36).slice(2, 10)}`
}

/** JSON 深拷贝；block 的 config/data 只包含 JSON 可序列化值 */
function cloneJSON<T>(value: T): T {
  return JSON.parse(JSON.stringify(value)) as T
}

export function createBlock(type: ReportBlockType, order: number): ReportBlock {
  return {
    id: generateBlockId(),
    type,
    order,
    config: cloneJSON(BLOCK_DEFINITIONS[type].defaultConfig),
    data: {},
  }
}

export function normalizeBlockOrders(blocks: ReportBlock[]): ReportBlock[] {
  return blocks.map((block, index) => ({ ...block, order: index }))
}

export function cloneTemplateBlocks(blocks: ReportBlock[]): ReportBlock[] {
  return normalizeBlockOrders(
    blocks.map((block) => ({
      ...block,
      id: generateBlockId(),
      config: cloneJSON(block.config),
      data: cloneJSON(block.data),
    })),
  )
}

/** 字符串哈希，用于从 block.id 派生稳定的随机种子 */
function hashString(input: string): number {
  let hash = 0
  for (let index = 0; index < input.length; index += 1) {
    hash = (hash << 5) - hash + input.charCodeAt(index)
    hash |= 0
  }
  return Math.abs(hash)
}

function createSeededRandom(seed: number): () => number {
  let state = seed || 1
  return () => {
    state = (state * 1664525 + 1013904223) >>> 0
    return state / 0x100000000
  }
}

function randomBetween(random: () => number, min: number, max: number): number {
  return Math.round(min + random() * (max - min))
}

/** 读取 config 中的字符串数组，过滤非字符串项 */
function readStringArray(value: unknown): string[] {
  if (!Array.isArray(value)) return []
  return value.filter((item): item is string => typeof item === 'string')
}

function buildChartPreview(block: ReportBlock, random: () => number): Record<string, unknown> {
  const configured = readStringArray(block.config.metrics)
  const metrics = (configured.length > 0 ? configured : ['search', 'social']).slice(0, 3)
  return {
    categories: [...CHART_CATEGORIES],
    series: metrics.map((metric) => ({
      name: METRIC_LABELS[metric] ?? metric,
      data: CHART_CATEGORIES.map(() => randomBetween(random, 20, 100)),
    })),
  }
}

function buildPiePreview(random: () => number): Record<string, unknown> {
  const names = ['搜索指数', '社交热度', '用户评价', '竞品讨论', '其他']
  return {
    series: names.map((name) => ({ name, value: randomBetween(random, 10, 100) })),
  }
}

function buildRadarPreview(block: ReportBlock, random: () => number): Record<string, unknown> {
  const configured = readStringArray(block.config.metrics)
  const metrics =
    configured.length > 0 ? configured : ['search', 'social', 'sentiment']
  return {
    indicators: metrics.map((metric) => ({
      name: METRIC_LABELS[metric] ?? metric,
      max: 100,
    })),
    series: [
      {
        name: '当前项目',
        values: metrics.map(() => randomBetween(random, 40, 95)),
      },
    ],
  }
}

function buildScorePreview(random: () => number): Record<string, unknown> {
  return {
    score: randomBetween(random, 72, 94),
    breakdown: [
      { name: '搜索热度', value: randomBetween(random, 60, 95) },
      { name: '社交声量', value: randomBetween(random, 60, 95) },
      { name: '用户口碑', value: randomBetween(random, 60, 95) },
    ],
  }
}

function buildTablePreview(block: ReportBlock, random: () => number): Record<string, unknown> {
  const configured = readStringArray(block.config.columns)
  const columns = configured.length > 0 ? configured : ['指标', '数值', '变化']
  const rows = Array.from({ length: 4 }, (_, rowIndex) => {
    const row: Record<string, string | number> = {}
    columns.forEach((column, columnIndex) => {
      if (columnIndex === 0) {
        row[column] = `示例指标 ${rowIndex + 1}`
      } else if (column.includes('变化') || column.includes('趋势')) {
        row[column] = `${randomBetween(random, -15, 25)}%`
      } else {
        row[column] = randomBetween(random, 30, 100)
      }
    })
    return row
  })
  return { rows }
}

function buildPersonaPreview(): Record<string, unknown> {
  return {
    personas: [
      {
        name: '林晓',
        role: '产品经理',
        age: 29,
        tags: ['效率工具', '数据驱动'],
        quote: '我需要更快地判断市场趋势，减少拍脑袋决策。',
      },
      {
        name: '陈默',
        role: '独立开发者',
        age: 33,
        tags: ['低成本验证', '快速上线'],
        quote: '希望用公开数据先验证产品方向，再投入开发。',
      },
    ],
  }
}

function buildPainPointsPreview(): Record<string, unknown> {
  return {
    items: [
      {
        title: '数据来源分散',
        severity: 4,
        description: '搜索、社交与评测数据分散在多个平台，难以统一对比。',
      },
      {
        title: '分析门槛高',
        severity: 3,
        description: '缺少分析经验时，很难从原始数据中提炼有效结论。',
      },
      {
        title: '报告产出耗时',
        severity: 5,
        description: '从整理数据到排版输出往往需要数小时甚至数天。',
      },
    ],
  }
}

function buildOpportunityPreview(): Record<string, unknown> {
  return {
    items: [
      {
        title: '一站式数据聚合',
        impact: 5,
        effort: 2,
        description: '接入多源数据，降低信息收集成本。',
      },
      {
        title: 'AI 自动洞察',
        impact: 4,
        effort: 3,
        description: '自动生成趋势判断与机会建议。',
      },
      {
        title: '报告模板化',
        impact: 3,
        effort: 1,
        description: '沉淀常用报告结构，快速复用。',
      },
      {
        title: '团队协作分享',
        impact: 3,
        effort: 4,
        description: '支持分享与版本管理，提升协作效率。',
      },
    ],
  }
}

/**
 * 获取 block 的预览数据：优先使用 block.data；
 * 为空时按 type + block.id 生成稳定示例数据，保证同一 block 每次渲染一致。
 */
export function getPreviewData(block: ReportBlock): Record<string, unknown> {
  if (Object.keys(block.data).length > 0) {
    return block.data
  }

  const random = createSeededRandom(hashString(block.id))

  switch (block.type) {
    case 'score':
      return buildScorePreview(random)
    case 'trend_chart':
    case 'bar_chart':
      return buildChartPreview(block, random)
    case 'pie_chart':
      return buildPiePreview(random)
    case 'radar':
      return buildRadarPreview(block, random)
    case 'table':
      return buildTablePreview(block, random)
    case 'persona':
      return buildPersonaPreview()
    case 'pain_points':
      return buildPainPointsPreview()
    case 'opportunity_grid':
      return buildOpportunityPreview()
    default:
      return {}
  }
}

/** 估算 blocks 序列化后的字节数，用于前端 1 MiB 预检 */
export function estimateBlocksBytes(blocks: ReportBlock[]): number {
  return new Blob([JSON.stringify(blocks)]).size
}
