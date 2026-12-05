/**
 * 数据源静态元数据
 * 后端只下发 code/name/category 与 config 值，描述、图标、品牌色、徽章和配置表单
 * schema 均属于 UI 关注点，在这里集中维护。
 */
import {
  AtSymbolIcon,
  ChartBarIcon,
  ChatBubbleLeftRightIcon,
  CloudArrowUpIcon,
  DevicePhoneMobileIcon,
  DocumentTextIcon,
  GlobeAltIcon,
  MagnifyingGlassIcon,
  StarIcon,
} from '@heroicons/vue/24/outline'
import type { Component } from 'vue'
import type { ConfigField, DataSourceCategory } from '@/types/datasource'

export interface CategoryMeta {
  label: string
  /** 展示顺序，数字越小越靠前 */
  order: number
  icon: Component
  /** Tailwind 色调 class（需保持完整类名，供 JIT 扫描） */
  color: string
}

/** 按 search → social → review → custom 的顺序声明，供分组展示 */
export const CATEGORY_META: Record<DataSourceCategory, CategoryMeta> = {
  search: {
    label: '搜索与趋势',
    order: 1,
    icon: MagnifyingGlassIcon,
    color: 'bg-brand-50 text-brand-600 ring-brand-500/20 dark:bg-brand-500/10 dark:text-brand-400',
  },
  social: {
    label: '社交媒体',
    order: 2,
    icon: ChatBubbleLeftRightIcon,
    color:
      'bg-accent-50 text-accent-600 ring-accent-500/20 dark:bg-accent-500/10 dark:text-accent-400',
  },
  review: {
    label: '评测平台',
    order: 3,
    icon: StarIcon,
    color:
      'bg-amber-50 text-amber-600 ring-amber-500/20 dark:bg-amber-500/10 dark:text-amber-400',
  },
  custom: {
    label: '自定义',
    order: 4,
    icon: CloudArrowUpIcon,
    color:
      'bg-emerald-50 text-emerald-600 ring-emerald-500/20 dark:bg-emerald-500/10 dark:text-emerald-400',
  },
}

export interface SourceMeta {
  description: string
  icon: Component
  /** 卡片图标的品牌色（Tailwind class） */
  brandColor: string
  badge?: '推荐' | 'Pro' | '自定义'
  configSchema: ConfigField[]
}

/** 9 个数据源 code 的静态元数据与配置表单 schema */
export const SOURCE_META: Record<string, SourceMeta> = {
  google_trends: {
    description: 'Google 全球搜索趋势与关键词热度',
    icon: MagnifyingGlassIcon,
    brandColor: 'bg-blue-50 text-blue-600 dark:bg-blue-500/10 dark:text-blue-400',
    configSchema: [
      {
        key: 'api_key',
        label: 'API Key',
        type: 'password',
        placeholder: '请输入 Google Trends API Key',
        sensitive: true,
        description: '用于调用 Google Trends 接口的访问凭证',
      },
      {
        key: 'base_url',
        label: '基础地址',
        type: 'text',
        placeholder: 'https://trends.google.com',
        description: '数据源接口的 origin 地址',
      },
    ],
  },
  baidu_index: {
    description: '百度搜索指数与关键词趋势（当前为模拟数据）',
    icon: ChartBarIcon,
    brandColor: 'bg-brand-50 text-brand-600 dark:bg-brand-500/10 dark:text-brand-400',
    badge: '推荐',
    configSchema: [
      {
        key: 'base_url',
        label: '基础地址',
        type: 'text',
        placeholder: 'https://index.baidu.com',
        description: '数据源接口的 origin 地址',
      },
    ],
  },
  weibo: {
    description: '微博实时热搜榜与话题热度',
    icon: ChatBubbleLeftRightIcon,
    brandColor: 'bg-rose-50 text-rose-600 dark:bg-rose-500/10 dark:text-rose-400',
    badge: '推荐',
    configSchema: [
      {
        key: 'base_url',
        label: '基础地址',
        type: 'text',
        placeholder: 'https://weibo.com',
        description: '数据源接口的 origin 地址',
      },
      {
        key: 'user_agent',
        label: 'User-Agent',
        type: 'text',
        placeholder: 'Mozilla/5.0 ...',
        description: '请求时使用的浏览器标识',
      },
      {
        key: 'rate_limit_per_minute',
        label: '每分钟请求上限',
        type: 'number',
        min: 1,
        max: 120,
        placeholder: '10',
        description: '限制请求频率，避免触发目标站点风控',
      },
      {
        key: 'respect_robots_txt',
        label: '遵守 robots.txt',
        type: 'switch',
        description: '关闭后可能违反目标站点的爬虫协议',
      },
    ],
  },
  twitter: {
    description: 'Twitter / X 平台舆情与话题数据',
    icon: AtSymbolIcon,
    brandColor: 'bg-neutral-50 text-neutral-600 dark:bg-neutral-500/10 dark:text-neutral-400',
    configSchema: [
      {
        key: 'api_key',
        label: 'API Key',
        type: 'password',
        placeholder: '请输入 Twitter API Key',
        sensitive: true,
        description: '用于调用 Twitter / X 接口的访问凭证',
      },
      {
        key: 'base_url',
        label: '基础地址',
        type: 'text',
        placeholder: 'https://api.twitter.com/2',
        description: '数据源接口的 origin 地址',
      },
    ],
  },
  reddit: {
    description: 'Reddit 社区讨论与用户反馈',
    icon: GlobeAltIcon,
    brandColor: 'bg-orange-50 text-orange-600 dark:bg-orange-500/10 dark:text-orange-400',
    configSchema: [
      {
        key: 'base_url',
        label: '基础地址',
        type: 'text',
        placeholder: 'https://www.reddit.com',
        description: '数据源接口的 origin 地址',
      },
    ],
  },
  zhihu: {
    description: '知乎热榜与问题讨论',
    icon: ChatBubbleLeftRightIcon,
    brandColor: 'bg-blue-50 text-blue-600 dark:bg-blue-500/10 dark:text-blue-400',
    configSchema: [
      {
        key: 'base_url',
        label: '基础地址',
        type: 'text',
        placeholder: 'https://www.zhihu.com',
        description: '数据源接口的 origin 地址',
      },
      {
        key: 'user_agent',
        label: 'User-Agent',
        type: 'text',
        placeholder: 'Mozilla/5.0 ...',
        description: '请求时使用的浏览器标识',
      },
      {
        key: 'limit',
        label: '热榜条数',
        type: 'number',
        min: 1,
        placeholder: '50',
        description: '单次请求知乎热榜的条目上限',
      },
      {
        key: 'rate_limit_per_minute',
        label: '每分钟请求上限',
        type: 'number',
        min: 1,
        max: 120,
        placeholder: '20',
        description: '限制请求频率，避免触发目标站点风控',
      },
      {
        key: 'respect_robots_txt',
        label: '遵守 robots.txt',
        type: 'switch',
        description: '关闭后可能违反目标站点的爬虫协议',
      },
    ],
  },
  g2: {
    description: 'G2 软件评测与用户口碑',
    icon: DocumentTextIcon,
    brandColor: 'bg-red-50 text-red-600 dark:bg-red-500/10 dark:text-red-400',
    badge: 'Pro',
    configSchema: [
      {
        key: 'api_key',
        label: 'API Key',
        type: 'password',
        placeholder: '请输入 G2 API Key',
        sensitive: true,
        description: '用于调用 G2 接口的访问凭证',
      },
      {
        key: 'base_url',
        label: '基础地址',
        type: 'text',
        placeholder: 'https://data.g2.com/api/v1',
        description: '数据源接口的 origin 地址',
      },
    ],
  },
  app_store: {
    description: '基于竞品 App 抓取 App Store 用户评论与评分',
    icon: DevicePhoneMobileIcon,
    brandColor:
      'bg-brand-50 text-brand-600 dark:bg-brand-500/10 dark:text-brand-400',
    badge: 'Pro',
    configSchema: [
      {
        key: 'base_url',
        label: '基础地址',
        type: 'text',
        placeholder: 'https://itunes.apple.com',
        description: '数据源接口的 origin 地址',
      },
      {
        key: 'user_agent',
        label: 'User-Agent',
        type: 'text',
        placeholder: 'Mozilla/5.0 ...',
        description: '请求 iTunes 接口时使用的浏览器标识',
      },
      {
        key: 'page_limit',
        label: '分页数量',
        type: 'number',
        min: 1,
        max: 10,
        placeholder: '3',
        description: '每次采集请求的评论分页数',
      },
      {
        key: 'max_reviews',
        label: '最大评论数',
        type: 'number',
        min: 10,
        max: 500,
        placeholder: '50',
        description: '单个 App 单次采集的评论上限',
      },
      {
        key: 'rate_limit_per_minute',
        label: '每分钟请求上限',
        type: 'number',
        min: 1,
        max: 120,
        placeholder: '30',
        description: '限制请求频率，避免触发 Apple 接口限流',
      },
      {
        key: 'respect_robots_txt',
        label: '遵守 robots.txt',
        type: 'switch',
        description: '关闭后可能违反目标站点的爬虫协议',
      },
      {
        key: 'health_app_id',
        label: '健康检查 App ID',
        type: 'text',
        placeholder: '414478124',
        description: '测试连接时使用的 App Store 应用 ID',
      },
    ],
  },
  custom_upload: {
    description: '上传 CSV / Excel / JSON 自定义数据',
    icon: CloudArrowUpIcon,
    brandColor:
      'bg-emerald-50 text-emerald-600 dark:bg-emerald-500/10 dark:text-emerald-400',
    badge: '自定义',
    configSchema: [],
  },
}
