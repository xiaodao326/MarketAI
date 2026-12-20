<script setup lang="ts">
import { computed } from 'vue'
import type { DataSourceItem } from '@/types/datasource'
import AppBadge from '@/components/ui/AppBadge.vue'
import {
  PlayIcon,
  SignalIcon,
  Cog6ToothIcon,
  BeakerIcon,
  ArrowUpTrayIcon,
  DocumentArrowDownIcon,
  ClockIcon,
  ShieldCheckIcon,
} from '@heroicons/vue/24/outline'

const props = defineProps<{
  source: DataSourceItem
  testing?: boolean
  syncing?: boolean
}>()

const emit = defineEmits<{
  (e: 'toggle', source: DataSourceItem, enabled: boolean): void
  (e: 'test', source: DataSourceItem): void
  (e: 'sync', source: DataSourceItem): void
  (e: 'preview', source: DataSourceItem): void
  (e: 'configure', source: DataSourceItem): void
  (e: 'import-csv'): void
  (e: 'download-template'): void
}>()

const SOURCE_STYLE: Record<string, { short: string; bg: string; text: string }> = {
  google_trends: { short: 'GT', bg: 'bg-sky-50 dark:bg-sky-500/15',     text: 'text-sky-700 dark:text-sky-300' },
  baidu_index:   { short: '度', bg: 'bg-blue-50 dark:bg-blue-500/15',   text: 'text-blue-700 dark:text-blue-300' },
  weibo:         { short: '微', bg: 'bg-rose-50 dark:bg-rose-500/15',   text: 'text-rose-700 dark:text-rose-300' },
  zhihu:         { short: '知', bg: 'bg-cyan-50 dark:bg-cyan-500/15',   text: 'text-cyan-700 dark:text-cyan-300' },
  reddit:        { short: 'Re', bg: 'bg-orange-50 dark:bg-orange-500/15', text: 'text-orange-700 dark:text-orange-300' },
  twitter:       { short: 'X',  bg: 'bg-slate-100 dark:bg-slate-700/60', text: 'text-slate-800 dark:text-slate-200' },
  app_store:     { short: 'AS', bg: 'bg-indigo-50 dark:bg-sky-500/15',  text: 'text-blue-700 dark:text-sky-300' },
  g2:            { short: 'G2', bg: 'bg-amber-50 dark:bg-amber-500/15', text: 'text-amber-700 dark:text-amber-300' },
  custom_upload: { short: 'CSV', bg: 'bg-emerald-50 dark:bg-emerald-500/15', text: 'text-emerald-700 dark:text-emerald-300' },
}

const style = computed(() => SOURCE_STYLE[props.source.code] || {
  short: props.source.code.slice(0, 2).toUpperCase(),
  bg: 'bg-neutral-100 dark:bg-neutral-800',
  text: 'text-neutral-700 dark:text-neutral-200',
})

const categoryLabel = computed(() => {
  switch (props.source.category) {
    case 'search': return '搜索引擎'
    case 'social': return '社交媒体'
    case 'review': return '产品评测'
    case 'custom': return '自定义导入'
    default: return props.source.category
  }
})

const modeMeta = computed<{ label: string; tone: 'success' | 'brand' | 'warning' | 'neutral' }>(() => {
  switch (props.source.crawlMode) {
    case 'live':    return { label: '公开直抓', tone: 'success' }
    case 'hybrid':  return { label: '公开 / 凭证增强', tone: 'brand' }
    case 'api_key': return { label: '需配置 API Key', tone: 'warning' }
    case 'upload':  return { label: 'CSV 手动导入', tone: 'neutral' }
    default:        return { label: props.source.crawlMode || '标准', tone: 'neutral' }
  }
})

const statusMeta = computed<{ label: string; tone: 'success' | 'warning' | 'danger' | 'neutral' }>(() => {
  if (!props.source.enabled) return { label: '已停用', tone: 'neutral' }
  switch (props.source.status) {
    case 'healthy':  return { label: '健康', tone: 'success' }
    case 'warning':  return { label: '告警', tone: 'warning' }
    case 'error':    return { label: '异常', tone: 'danger' }
    default:         return { label: '已停用', tone: 'neutral' }
  }
})

function formatTime(val: string | null) {
  if (!val) return '尚未执行'
  const d = new Date(val.replace(' ', 'T'))
  if (isNaN(d.getTime())) return val
  return d.toLocaleString('zh-CN', { month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit' })
}
</script>

<template>
  <div
    :class="[
      'group relative flex flex-col justify-between rounded-xl bg-[color:var(--color-surface)] border border-[color:var(--color-border)] shadow-card p-5 transition-all duration-200',
      source.enabled
        ? 'hover:shadow-card-hover hover:border-[color:var(--color-border-strong)]'
        : 'opacity-75',
    ]"
  >
    <div>
      <!-- 顶部: 标识 + 开关 -->
      <div class="flex items-start justify-between gap-3 mb-3">
        <div class="flex items-center gap-3 min-w-0">
          <div
            :class="[
              'w-10 h-10 rounded-lg flex items-center justify-center font-bold text-xs tracking-tight flex-shrink-0 border border-black/5 dark:border-white/5',
              style.bg,
              style.text,
            ]"
          >
            {{ style.short }}
          </div>
          <div class="min-w-0">
            <div class="flex items-center gap-2">
              <h3 class="text-[15px] font-semibold text-neutral-900 dark:text-neutral-100 truncate">
                {{ source.name }}
              </h3>
              <span
                v-if="source.userOverride"
                class="px-1.5 py-0.5 text-[10px] font-medium rounded bg-brand-50 text-brand-700 dark:bg-brand-500/15 dark:text-brand-300"
              >已自定义</span>
            </div>
            <div class="flex items-center gap-1.5 mt-0.5 text-xs text-neutral-500 dark:text-neutral-400">
              <span>{{ categoryLabel }}</span>
              <span>·</span>
              <span class="font-mono text-[11px]">{{ source.code }}</span>
            </div>
          </div>
        </div>

        <!-- 启用开关 -->
        <button
          type="button"
          role="switch"
          :aria-checked="source.enabled"
          :title="source.enabled ? '点击禁用该数据源' : '点击启用该数据源'"
          :class="[
            'relative inline-flex h-5 w-9 flex-shrink-0 cursor-pointer rounded-full border-2 border-transparent transition-colors duration-200 ease-in-out focus:outline-none',
            source.enabled ? 'bg-brand-600 dark:bg-brand-500' : 'bg-neutral-300 dark:bg-neutral-700',
          ]"
          @click="emit('toggle', source, !source.enabled)"
        >
          <span
            :class="[
              'pointer-events-none inline-block h-4 w-4 transform rounded-full bg-white shadow transition duration-200 ease-in-out',
              source.enabled ? 'translate-x-4' : 'translate-x-0',
            ]"
          />
        </button>
      </div>

      <!-- 状态与模式标签 -->
      <div class="flex items-center flex-wrap gap-1.5 mb-3">
        <AppBadge :tone="statusMeta.tone" dot size="sm">{{ statusMeta.label }}</AppBadge>
        <AppBadge :tone="modeMeta.tone" outline size="sm">{{ modeMeta.label }}</AppBadge>
        <span
          v-if="source.consecutiveFailures > 0"
          class="text-[11px] font-medium text-amber-600 dark:text-amber-400"
        >连续失败 {{ source.consecutiveFailures }} 次</span>
      </div>

      <!-- 能力描述 -->
      <p class="text-xs text-neutral-600 dark:text-neutral-400 leading-relaxed min-h-[36px] mb-4">
        {{ source.description || '多维度市场趋势数据采集源' }}
      </p>

      <!-- 关键参数条 -->
      <div class="grid grid-cols-2 gap-2 px-3 py-2.5 rounded-lg bg-[color:var(--color-surface-muted)] text-[11px] mb-4">
        <div class="flex items-center gap-1.5 text-neutral-600 dark:text-neutral-300">
          <ClockIcon class="w-3.5 h-3.5 text-neutral-400 flex-shrink-0" />
          <span class="truncate">
            {{ source.syncIntervalHours > 0 ? `每 ${source.syncIntervalHours} 小时` : '按需导入' }}
          </span>
        </div>
        <div class="flex items-center gap-1.5 text-neutral-600 dark:text-neutral-300">
          <ShieldCheckIcon class="w-3.5 h-3.5 text-neutral-400 flex-shrink-0" />
          <span class="tabular-nums">可信度 {{ Math.round((source.defaultConfidence ?? 1) * 100) }}%</span>
        </div>
        <div class="col-span-2 text-neutral-500 dark:text-neutral-400 flex items-center justify-between pt-1 border-t border-[color:var(--color-border)]">
          <span>上次同步</span>
          <span class="tabular-nums">{{ formatTime(source.lastSyncAt) }}</span>
        </div>
      </div>
    </div>

    <!-- 操作栏 -->
    <div v-if="source.code === 'custom_upload'" class="flex items-center gap-2 pt-3 border-t border-[color:var(--color-border)]">
      <button
        type="button"
        class="flex-1 inline-flex items-center justify-center gap-1.5 h-8 px-3 rounded-md bg-brand-600 hover:bg-brand-700 text-white text-xs font-medium transition-colors"
        @click="emit('import-csv')"
      >
        <ArrowUpTrayIcon class="w-3.5 h-3.5" />导入 CSV 数据
      </button>
      <button
        type="button"
        class="inline-flex items-center justify-center gap-1 h-8 px-2.5 rounded-md border border-[color:var(--color-border)] text-neutral-600 dark:text-neutral-300 hover:bg-[color:var(--color-surface-muted)] text-xs font-medium transition-colors"
        title="下载标准 CSV 模板"
        @click="emit('download-template')"
      >
        <DocumentArrowDownIcon class="w-3.5 h-3.5" />模板
      </button>
    </div>

    <div v-else class="flex items-center gap-1.5 pt-3 border-t border-[color:var(--color-border)]">
      <button
        type="button"
        class="flex-1 inline-flex items-center justify-center gap-1 h-8 px-2.5 rounded-md bg-brand-50 hover:bg-brand-100 text-brand-700 dark:bg-brand-500/15 dark:hover:bg-brand-500/25 dark:text-brand-300 text-xs font-medium transition-colors"
        @click="emit('preview', source)"
      >
        <BeakerIcon class="w-3.5 h-3.5" />试抓
      </button>
      <button
        type="button"
        :disabled="syncing || !source.enabled"
        class="flex-1 inline-flex items-center justify-center gap-1 h-8 px-2.5 rounded-md border border-[color:var(--color-border)] text-neutral-700 dark:text-neutral-200 hover:bg-[color:var(--color-surface-muted)] disabled:opacity-45 disabled:cursor-not-allowed text-xs font-medium transition-colors"
        @click="emit('sync', source)"
      >
        <PlayIcon class="w-3.5 h-3.5" />{{ syncing ? '同步中' : '同步' }}
      </button>
      <button
        type="button"
        :disabled="testing"
        class="inline-flex items-center justify-center w-8 h-8 rounded-md border border-[color:var(--color-border)] text-neutral-500 hover:text-emerald-600 hover:border-emerald-300 hover:bg-emerald-50 dark:hover:bg-emerald-500/10 disabled:opacity-45 transition-colors"
        title="测试连通性"
        @click="emit('test', source)"
      >
        <SignalIcon :class="['w-3.5 h-3.5', testing && 'animate-pulse text-brand-500']" />
      </button>
      <button
        type="button"
        class="inline-flex items-center justify-center w-8 h-8 rounded-md border border-[color:var(--color-border)] text-neutral-500 hover:text-brand-600 hover:border-brand-300 hover:bg-brand-50 dark:hover:bg-brand-500/10 transition-colors"
        title="配置凭证与参数"
        @click="emit('configure', source)"
      >
        <Cog6ToothIcon class="w-3.5 h-3.5" />
      </button>
    </div>
  </div>
</template>
