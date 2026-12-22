<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useProjectStore } from '@/stores/project'
import { useDashboard } from '@/composables/useDashboard'
import { useDataSources } from '@/composables/useDataSources'
import { usePermission } from '@/composables/usePermission'
import MetricCard from '@/components/dashboard/MetricCard.vue'
import TrendChart from '@/components/dashboard/TrendChart.vue'
import KeywordRankList from '@/components/dashboard/KeywordRankList.vue'
import AnomalyList from '@/components/dashboard/AnomalyList.vue'
import BaiduCredentialCard from '@/components/dashboard/BaiduCredentialCard.vue'
import PageHeader from '@/components/ui/PageHeader.vue'
import AppBadge from '@/components/ui/AppBadge.vue'
import AppButton from '@/components/ui/AppButton.vue'
import AppSkeleton from '@/components/ui/AppSkeleton.vue'
import { toast } from '@/utils/feedback'
import {
  MagnifyingGlassIcon,
  ChatBubbleLeftRightIcon,
  BuildingOffice2Icon,
  FaceSmileIcon,
  ArrowPathIcon,
  CloudArrowDownIcon,
  ExclamationCircleIcon,
} from '@heroicons/vue/24/outline'
import type { Metrics } from '@/types/dashboard'
import type { Component } from 'vue'

const route = useRoute()
const router = useRouter()
const projectStore = useProjectStore()
const { canEditContent } = usePermission()
const { collectProjectAll } = useDataSources()

const projectId = computed(() => Number(route.params.id))
const project = computed(() => projectStore.currentProject)
const collecting = ref(false)

const { metrics, trendData, topKeywords, anomalies, timeRange, loading, error, refresh } = useDashboard(projectId)

async function handleTriggerCollect() {
  if (collecting.value) return
  collecting.value = true
  try {
    await collectProjectAll(projectId.value)
    toast.success('已启动多源爬虫并发采集，即将自动刷新图表')
    setTimeout(() => {
      void refresh()
      collecting.value = false
    }, 3500)
    // 较慢的外部源（如 Reddit 回退通道）完成后再补刷一次
    setTimeout(() => {
      void refresh()
    }, 12000)
  } catch (e) {
    collecting.value = false
    toast.error((e as Error).message || '触发采集失败')
  }
}

interface MetricConfig {
  key: keyof Metrics
  label: string
  icon: Component
  format: (v: number) => string
  tone: 'brand' | 'accent' | 'warning' | 'success'
}

const METRIC_CONFIG: MetricConfig[] = [
  { key: 'searchHeatIndex',     label: '搜索热度', icon: MagnifyingGlassIcon,     format: v => v.toLocaleString(), tone: 'brand' },
  { key: 'socialMentions',      label: '社媒讨论', icon: ChatBubbleLeftRightIcon, format: v => v.toLocaleString(), tone: 'accent' },
  { key: 'competitorActiveCount', label: '活跃关键词', icon: BuildingOffice2Icon,   format: v => String(v),          tone: 'success' },
  { key: 'sentimentScore',      label: '情感值（代理）', icon: FaceSmileIcon,      format: v => `${v}%`,            tone: 'warning' },
]

const TIME_RANGES = [
  { label: '7 天',  value: '7d' as const },
  { label: '30 天', value: '30d' as const },
  { label: '90 天', value: '90d' as const },
]

/** 趋势序列是否至少有一个非零值；用于区分“加载中/空数据”和真正有数据 */
const hasTrendData = computed(() => {
  if (!trendData.value) return false
  return trendData.value.series.some((series) => series.data.some((value) => Number(value) !== 0))
})

const metricCards = computed(() => {
  if (!metrics.value) return []
  return METRIC_CONFIG.map((cfg) => ({
    key: cfg.key,
    label: cfg.label,
    icon: cfg.icon,
    value: cfg.format(metrics.value![cfg.key].current),
    delta: metrics.value![cfg.key].delta,
    trend: metrics.value![cfg.key].trend,
    tone: cfg.tone,
  }))
})

onMounted(async () => {
  if (!project.value || project.value.id !== projectId.value) {
    try {
      await projectStore.fetchDetail(projectId.value)
    } catch {
      router.replace('/projects')
    }
  }
})
</script>

<template>
  <div class="max-w-[1400px] mx-auto">
    <PageHeader title="趋势仪表盘" backable @back="router.push(`/projects/${projectId}`)">
      <template #subtitle>
        <span v-if="project">{{ project.name }} · 实时市场指标与趋势</span>
        <span v-else>实时市场指标与趋势</span>
      </template>
      <template #actions>
        <div class="inline-flex items-center p-0.5 rounded-md bg-[color:var(--color-surface-muted)] border border-[color:var(--color-border)]">
          <button
            v-for="r in TIME_RANGES"
            :key="r.value"
            type="button"
            :class="[
              'px-3 py-1.5 text-xs font-medium rounded transition-all',
              timeRange === r.value
                ? 'bg-[color:var(--color-surface)] text-neutral-900 dark:text-neutral-100 shadow-sm'
                : 'text-neutral-500 hover:text-neutral-700 dark:hover:text-neutral-200',
            ]"
            @click="timeRange = r.value"
          >{{ r.label }}</button>
        </div>
        <AppBadge v-if="project?.industry" tone="neutral" outline>{{ project.industry }}</AppBadge>
        <AppButton
          v-if="canEditContent"
          variant="secondary"
          size="sm"
          :loading="collecting"
          @click="handleTriggerCollect"
        >
          <CloudArrowDownIcon class="w-4 h-4" />立即采集
        </AppButton>
        <button
          class="w-9 h-9 inline-flex items-center justify-center rounded-md border border-[color:var(--color-border)] text-neutral-500 hover:text-brand-600 hover:border-brand-300 hover:bg-brand-50 dark:hover:bg-brand-500/10 transition-colors disabled:opacity-40"
          :disabled="loading"
          title="刷新"
          @click="refresh"
        >
          <ArrowPathIcon :class="['w-4 h-4', loading && 'animate-spin']" />
        </button>
      </template>
    </PageHeader>

    <!-- 数据来源说明：准确反映当前多源真实爬虫聚合口径 -->
    <p class="mb-4 text-[11px] leading-relaxed text-neutral-400">
      数据说明：搜索热度聚合百度指数、Google Trends 与自定义上传；社媒讨论聚合微博、知乎、Reddit、Twitter/X 与 NewsNow 实时热榜；
      活跃关键词为真实去重关键词数；情感值为搜索热度的代理指标。
    </p>

    <BaiduCredentialCard
      v-if="!loading && metrics && metrics.searchHeatIndex.current === 0"
      :project-id="projectId"
      @refresh="refresh"
    />

    <!-- 错误提示 -->
    <div
      v-if="error"
      class="bg-red-50 dark:bg-red-500/10 border border-red-200 dark:border-red-700/40 rounded-lg p-4 flex items-center justify-between mb-6"
    >
      <p class="text-sm text-red-700 dark:text-red-300 flex items-center gap-2">
        <ExclamationCircleIcon class="w-4 h-4 flex-shrink-0" />{{ error }}
      </p>
      <button
        class="ml-4 px-3 py-1.5 bg-red-500 hover:bg-red-600 text-white text-xs font-medium rounded-md transition-colors flex-shrink-0"
        @click="refresh"
      >重试</button>
    </div>

    <!-- 新项目/数据源未同步时的空态提示 -->
    <div
      v-if="!loading && metrics && !hasTrendData"
      class="mb-6 flex flex-wrap items-center justify-between gap-3 rounded-lg border border-amber-200 bg-amber-50 p-4 text-xs leading-relaxed text-amber-700 dark:border-amber-500/30 dark:bg-amber-500/10 dark:text-amber-300"
    >
      <div class="flex items-start gap-2 flex-1 min-w-[220px]">
        <ExclamationCircleIcon class="mt-0.5 h-4 w-4 flex-shrink-0" />
        <span>
          暂无趋势数据。你可以立即触发一次多源爬虫采集（后台写入约需 5–30 秒），或在数据源管理中启用更多公开采集源。
        </span>
      </div>
      <AppButton
        v-if="canEditContent"
        variant="primary"
        size="sm"
        :loading="collecting"
        @click="handleTriggerCollect"
      >
        <CloudArrowDownIcon class="w-4 h-4" />立即采集数据
      </AppButton>
    </div>

    <!-- 4 指标卡 -->
    <div class="grid grid-cols-1 sm:grid-cols-2 xl:grid-cols-4 gap-4 mb-6">
      <template v-if="loading && !metrics">
        <div v-for="i in 4" :key="i" class="rounded-xl bg-[color:var(--color-surface)] border border-[color:var(--color-border)] p-5">
          <AppSkeleton height="12px" width="40%" />
          <AppSkeleton class="mt-4" height="28px" width="60%" />
        </div>
      </template>
      <MetricCard
        v-for="card in metricCards"
        :key="card.key"
        :icon="card.icon"
        :label="card.label"
        :value="card.value"
        :delta="card.delta"
        :trend="card.trend"
        :tone="card.tone"
      />
    </div>

    <!-- 趋势图 -->
    <div class="mb-6">
      <div v-if="loading && !trendData" class="rounded-xl bg-[color:var(--color-surface)] border border-[color:var(--color-border)] p-5">
        <AppSkeleton height="16px" width="20%" />
        <AppSkeleton class="mt-4" height="280px" />
      </div>
      <TrendChart v-else-if="trendData" :trend-data="trendData" :time-range="timeRange" />
      <div
        v-else-if="!loading"
        class="rounded-xl bg-[color:var(--color-surface)] border border-[color:var(--color-border)] h-80 flex items-center justify-center text-sm text-neutral-400"
      >暂无趋势数据</div>
    </div>

    <!-- 双栏 -->
    <div class="grid grid-cols-1 lg:grid-cols-2 gap-5">
      <div v-if="loading && !topKeywords.length" class="rounded-xl bg-[color:var(--color-surface)] border border-[color:var(--color-border)] p-5">
        <AppSkeleton height="16px" width="30%" />
        <AppSkeleton class="mt-4" :rows="5" />
      </div>
      <KeywordRankList v-else :keywords="topKeywords" />

      <div v-if="loading && !anomalies.length" class="rounded-xl bg-[color:var(--color-surface)] border border-[color:var(--color-border)] p-5">
        <AppSkeleton height="16px" width="30%" />
        <AppSkeleton class="mt-4" :rows="5" height="40px" />
      </div>
      <AnomalyList v-else :anomalies="anomalies" />
    </div>
  </div>
</template>
