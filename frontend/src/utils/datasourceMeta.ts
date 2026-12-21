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
  FireIcon,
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
    description: '配置 SerpAPI api_key 抓取 0-100 真实时序曲线；未配置时自动抓取公开 Trending RSS 与搜索联想热度',
    icon: MagnifyingGlassIcon,
    brandColor: 'bg-blue-50 text-blue-600 dark:bg-blue-500/10 dark:text-blue-400',
    configSchema: [
      {
        key: 'api_key',
        label: 'SerpAPI Key（可选）',
        type: 'password',
        placeholder: '留空使用公开 Trending RSS + 搜索联想模式',
        sensitive: true,
        description: '配置后直连 SerpAPI 获取 Google Trends 0-100 每日精确曲线',
      },
      {
        key: 'geo',
        label: '国家 / 地区代码 (Geo)',
        type: 'text',
        placeholder: 'US',
        description: '例如 US / CN / SG，默认 US',
      },
      {
        key: 'serpapi_url',
        label: 'SerpAPI 端点地址',
        type: 'text',
        placeholder: 'https://serpapi.com/search.json',
        description: '仅允许 serpapi.com 官方 HTTPS 地址',
      },
    ],
  },
  baidu_index: {
    description: '直连百度指数官方接口（含 ptbk 解密），需配置 BDUSS Cookie 与 Cipher-Text 请求头',
    icon: ChartBarIcon,
    brandColor: 'bg-brand-50 text-brand-600 dark:bg-brand-500/10 dark:text-brand-400',
    badge: '推荐',
    configSchema: [
      {
        key: 'baidu_cookie_secret',
        label: 'BDUSS Cookie',
        type: 'password',
        placeholder: '粘贴百度指数登录态 BDUSS 值或完整 Cookie',
        sensitive: true,
        description: '服务端 AES-256-GCM 加密保存，不暴露明文',
      },
      {
        key: 'baidu_cipher_token',
        label: 'Cipher-Text 请求头',
        type: 'password',
        placeholder: '从 index.baidu.com 请求头复制 Cipher-Text',
        sensitive: true,
        description: '百度指数接口必需校验头',
      },
      {
        key: 'base_url',
        label: '基础地址',
        type: 'text',
        placeholder: 'https://index.baidu.com',
        description: '仅允许 index.baidu.com 官方 HTTPS 地址',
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
    description: '对接 X (Twitter) API v2 /tweets/counts/recent，精准统计关键词每日推文提及量，需配置 Bearer Token',
    icon: AtSymbolIcon,
    brandColor: 'bg-neutral-50 text-neutral-600 dark:bg-neutral-500/10 dark:text-neutral-400',
    configSchema: [
      {
        key: 'bearer_token',
        label: 'Bearer Token',
        type: 'password',
        placeholder: '请输入 X Developer Portal API v2 Bearer Token',
        sensitive: true,
        description: '必需凭证，用于调用 /2/tweets/counts/recent（兼容旧版 api_key）',
      },
      {
        key: 'base_url',
        label: '基础地址',
        type: 'text',
        placeholder: 'https://api.twitter.com/2',
        description: '仅允许 api.twitter.com / api.x.com 官方 HTTPS 地址',
      },
    ],
  },
  reddit: {
    description: '优先走官方 OAuth2 / 公开 JSON，云服务器 IP 受限时自动回退 Arctic Shift 公开检索',
    icon: GlobeAltIcon,
    brandColor: 'bg-orange-50 text-orange-600 dark:bg-orange-500/10 dark:text-orange-400',
    configSchema: [
      {
        key: 'client_id',
        label: 'OAuth2 Client ID（可选）',
        type: 'text',
        placeholder: 'Reddit App Client ID（留空走公开通道）',
        description: '与 Client Secret 同时配置时启用官方 OAuth2 通道',
      },
      {
        key: 'client_secret',
        label: 'OAuth2 Client Secret（可选）',
        type: 'password',
        placeholder: 'Reddit App Client Secret',
        sensitive: true,
        description: '服务端 AES-256-GCM 加密保存',
      },
      {
        key: 'subreddit',
        label: '限定 Subreddit（可选）',
        type: 'text',
        placeholder: '如 SaaS / startups，留空搜索全站',
        description: 'Arctic Shift 回退模式默认检索 SaaS 版块',
      },
      {
        key: 'base_url',
        label: '基础地址',
        type: 'text',
        placeholder: 'https://www.reddit.com',
        description: '仅允许 reddit.com / oauth.reddit.com 官方 HTTPS 地址',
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
        key: 'cookie_token',
        label: '知乎 Cookie（可选）',
        type: 'password',
        placeholder: '可选，配置后降低实时热榜 403 拦截概率',
        sensitive: true,
        description: '服务端 AES-256-GCM 加密保存',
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
    description: '对接 G2 Data API 采集 B2B SaaS 产品评论数与星级评分，需配置企业 api_key',
    icon: DocumentTextIcon,
    brandColor: 'bg-red-50 text-red-600 dark:bg-red-500/10 dark:text-red-400',
    badge: 'Pro',
    configSchema: [
      {
        key: 'api_key',
        label: 'G2 API Key',
        type: 'password',
        placeholder: '请输入 G2 Data API Key',
        sensitive: true,
        description: '用于调用 G2 Data API 的企业访问凭证',
      },
      {
        key: 'base_url',
        label: '基础地址',
        type: 'text',
        placeholder: 'https://data.g2.com/api/v1',
        description: '仅允许 data.g2.com 官方 HTTPS 地址',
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
        key: 'country',
        label: '国家 / 地区代码',
        type: 'text',
        placeholder: 'cn',
        description: 'iTunes 搜索地区代码（如 cn / us / jp），默认 cn',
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
  newsnow: {
    description: '通过 NewsNow 实时聚合微博、知乎、百度等多平台热榜（免登录、支持自建 Sidecar）',
    icon: FireIcon,
    brandColor: 'bg-amber-50 text-amber-600 dark:bg-amber-500/10 dark:text-amber-400',
    badge: '推荐',
    configSchema: [
      {
        key: 'platforms',
        label: '聚合平台列表',
        type: 'text',
        placeholder: 'weibo,zhihu,baidu',
        description: '逗号分隔的 NewsNow 平台 ID，默认 weibo,zhihu,baidu',
      },
      {
        key: 'base_url',
        label: 'NewsNow 服务地址',
        type: 'text',
        placeholder: 'https://newsnow.busiyi.world',
        description: '留空使用环境变量 MARKETAI_NEWSNOW_BASE_URL 或本地 Sidecar',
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
