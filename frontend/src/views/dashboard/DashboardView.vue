<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useProjectStore } from '@/stores/project'
import { useDashboard } from '@/composables/useDashboard'
import { datasourceApi } from '@/api/datasource'
import MetricCard from '@/components/dashboard/MetricCard.vue'
import TrendChart from '@/components/dashboard/TrendChart.vue'
import KeywordRankList from '@/components/dashboard/KeywordRankList.vue'
import AnomalyList from '@/components/dashboard/AnomalyList.vue'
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
  ExclamationCircleIcon,
  CloudArrowDownIcon,
} from '@heroicons/vue/24/outline'
import type { Metrics } from '@/types/dashboard'
import type { Component } from 'vue'

const route = useRoute()
const router = useRouter()
const projectStore = useProjectStore()

const projectId = computed(() => Number(route.params.id))
const project = computed(() => projectStore.currentProject)
const collecting = ref(false)

const { metrics, trendData, topKeywords, anomalies, timeRange, loading, error, refresh } = useDashboard(projectId)

interface MetricConfig {
  key: keyof Metrics
  label: string
  icon: Component
  format: (v: number) => string
  tone: 'brand' | 'accent' | 'warning' | 'success'
}

const METRIC_CONFIG: MetricConfig[] = [
  { key: 'searchHeatIndex',       label: '搜索热度', icon: MagnifyingGlassIcon,     format: (v) => v.toLocaleString(), tone: 'brand' },
  { key: 'socialMentions',        label: '社媒讨论', icon: ChatBubbleLeftRightIcon, format: (v) => v.toLocaleString(), tone: 'accent' },
  { key: 'competitorActiveCount', label: '活跃词数', icon: BuildingOffice2Icon,     format: (v) => String(v),          tone: 'success' },
  { key: 'sentimentScore',        label: '情感指数', icon: FaceSmileIcon,           format: (v) => `${v}%`,            tone: 'warning' },
]

const TIME_RANGES = [
  { label: '7 天',  value: '7d' as const },
  { label: '30 天', value: '30d' as const },
  { label: '90 天', value: '90d' as const },
]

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

async function handleTriggerCollect() {
  collecting.value = true
  try {
    await datasourceApi.collectForProject(projectId.value)
    toast.success('已启动多源爬虫采集，约 5 秒后自动刷新图表')
    setTimeout(() => {
      refresh()
      collecting.value = false
    }, 5500)
  } catch (e: unknown) {
    collecting.value = false
    toast.error(e instanceof Error ? e.message : '触发采集失败')
  }
}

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
        <span v-if="project">{{ project.name }} · 多数据源聚合实时市场趋势</span>
        <span v-else>多数据源聚合实时市场趋势</span>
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
        <AppButton variant="secondary" size="sm" :loading="collecting" @click="handleTriggerCollect">
          <CloudArrowDownIcon class="w-4 h-4" />立即采集
        </AppButton>
        <button
          type="button"
          class="w-9 h-9 inline-flex items-center justify-center rounded-md border border-[color:var(--color-border)] text-neutral-500 hover:text-brand-600 hover:border-brand-300 hover:bg-brand-50 dark:hover:bg-brand-500/10 transition-colors disabled:opacity-40"
          :disabled="loading"
          title="刷新"
          @click="refresh"
        >
          <ArrowPathIcon :class="['w-4 h-4', loading && 'animate-spin']" />
        </button>
      </template>
    </PageHeader>

    <!-- 错误提示 -->
    <div
      v-if="error"
      class="bg-red-50 dark:bg-red-500/10 border border-red-200 dark:border-red-700/40 rounded-lg p-4 flex items-center justify-between mb-6"
    >
      <p class="text-sm text-red-700 dark:text-red-300 flex items-center gap-2">
        <ExclamationCircleIcon class="w-4 h-4 flex-shrink-0" />{{ error }}
      </p>
      <button
        type="button"
        class="ml-4 px-3 py-1.5 bg-red-500 hover:bg-red-600 text-white text-xs font-medium rounded-md transition-colors flex-shrink-0"
        @click="refresh"
      >重试</button>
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
        class="rounded-xl bg-[color:var(--color-surface)] border border-[color:var(--color-border)] h-80 flex flex-col items-center justify-center gap-3 text-sm text-neutral-400"
      >
        <p>暂无趋势数据，可立即触发多源爬虫抓取或导入 CSV 数据</p>
        <div class="flex items-center gap-2">
          <AppButton variant="primary" size="sm" :loading="collecting" @click="handleTriggerCollect">
            <CloudArrowDownIcon class="w-4 h-4" />触发多源数据采集
          </AppButton>
          <AppButton variant="secondary" size="sm" @click="router.push('/datasources')">
            前往数据采集中心
          </AppButton>
        </div>
      </div>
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
