<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import type { Component } from 'vue'
import {
  ArrowPathIcon,
  ChartBarIcon,
  CircleStackIcon,
  CloudArrowUpIcon,
  ExclamationTriangleIcon,
} from '@heroicons/vue/24/outline'
import PageHeader from '@/components/ui/PageHeader.vue'
import AppCard from '@/components/ui/AppCard.vue'
import AppButton from '@/components/ui/AppButton.vue'
import AppEmpty from '@/components/ui/AppEmpty.vue'
import AppSkeleton from '@/components/ui/AppSkeleton.vue'
import DataSourceCard from '@/components/datasources/DataSourceCard.vue'
import SyncLogStream from '@/components/datasources/SyncLogStream.vue'
import DataSourceConfigModal from '@/components/datasources/DataSourceConfigModal.vue'
import CrawlPreviewModal from '@/components/datasources/CrawlPreviewModal.vue'
import CustomUploadWizard from '@/components/datasources/CustomUploadWizard.vue'
import { useDataSources } from '@/composables/useDataSources'
import { useProjectStore } from '@/stores/project'
import { CATEGORY_META } from '@/utils/datasourceMeta'
import { confirm, toast } from '@/utils/feedback'
import type { DataSource, DataSourceCategory, SourceStatsItem } from '@/types/datasource'

const { sources, stats, logs, loading, loadAll, toggleSource, triggerSync } = useDataSources()
const projectStore = useProjectStore()

const errorMessage = ref('')
const configOpen = ref(false)
const configSource = ref<DataSource | null>(null)
const previewOpen = ref(false)
const previewSource = ref<DataSource | null>(null)
const wizardOpen = ref(false)
/** 正在执行启停/同步的数据源 code，避免重复点击 */
const activeCode = ref<string | null>(null)

interface StatCard {
  label: string
  value: string | number
  hint: string
  icon: Component
  iconClass: string
}

const enabledSources = computed(() => sources.value.filter((source) => source.enabled))

const availableSources = computed(() => sources.value.filter((source) => !source.enabled))

// 已连接数据源按数据源分类的展示顺序（搜索 → 社交 → 评测 → 自定义）分组
const categoryGroups = computed(() => {
  return (Object.keys(CATEGORY_META) as DataSourceCategory[])
    .map((category) => ({ category, meta: CATEGORY_META[category] }))
    .sort((a, b) => a.meta.order - b.meta.order)
    .map(({ category, meta }) => ({
      category,
      meta,
      sources: enabledSources.value.filter((source) => source.category === category),
    }))
    .filter((group) => group.sources.length > 0)
})

const statCards = computed<StatCard[]>(() => {
  const data = stats.value
  const last7Days = data?.last7Days
  const rawConfidence = Number(last7Days?.avgConfidence)
  // 近 7 天无记录或平均置信度为 0 时无意义，展示 — 而不是 0.0%
  const quality =
    last7Days && last7Days.records > 0 && Number.isFinite(rawConfidence) && rawConfidence > 0
      ? `${(rawConfidence * 100).toFixed(1)}%`
      : '—'
  const today = data?.today

  return [
    {
      label: '已接入数据源',
      value: data?.enabledSourceCount ?? enabledSources.value.length,
      hint: `共 ${sources.value.length} 个可用数据源`,
      icon: CircleStackIcon,
      iconClass: 'text-brand-600 dark:text-brand-400',
    },
    {
      label: '今日同步条数',
      value: (today?.records ?? 0).toLocaleString(),
      hint: `成功 ${today?.success ?? 0} / 失败 ${today?.failed ?? 0}`,
      icon: ArrowPathIcon,
      iconClass: 'text-brand-600 dark:text-brand-400',
    },
    {
      label: '数据质量',
      value: quality,
      hint: '近 7 天平均置信度',
      icon: ChartBarIcon,
      iconClass: 'text-emerald-600 dark:text-emerald-400',
    },
    {
      label: '异常数',
      value: data?.errorSourceCount ?? 0,
      hint: '需要关注的数据源数量',
      icon: ExclamationTriangleIcon,
      iconClass: 'text-red-600 dark:text-red-400',
    },
  ]
})

function getErrorMessage(error: unknown): string {
  return error instanceof Error && error.message ? error.message : '操作失败，请稍后重试'
}

function sourceStats(code: string): SourceStatsItem | undefined {
  return stats.value?.sources.find((item) => item.code === code)
}

async function loadData(): Promise<void> {
  errorMessage.value = ''
  try {
    await loadAll()
  } catch (error) {
    errorMessage.value = getErrorMessage(error)
    toast.error(`数据源加载失败：${errorMessage.value}`)
  }
}

function openConfig(source: DataSource): void {
  configSource.value = source
  configOpen.value = true
}

function openPreview(source: DataSource): void {
  previewSource.value = source
  previewOpen.value = true
}

async function handleToggle(source: DataSource): Promise<void> {
  if (activeCode.value) return

  const enabling = !source.enabled
  const ok = await confirm(
    enabling
      ? `启用「${source.name}」后将按同步频率自动采集数据。`
      : `禁用「${source.name}」后将停止自动采集，已采集的数据不受影响。`,
    enabling ? '启用数据源' : '禁用数据源',
    {
      type: enabling ? 'info' : 'warning',
      confirmText: enabling ? '启用' : '禁用',
      danger: !enabling,
    },
  )
  if (!ok) return

  activeCode.value = source.code
  try {
    await toggleSource(source.code, enabling)
    toast.success(enabling ? '数据源已启用' : '数据源已禁用')
    await loadData()
  } catch (error) {
    toast.error(`操作失败：${getErrorMessage(error)}`)
  } finally {
    activeCode.value = null
  }
}

async function handleSync(source: DataSource): Promise<void> {
  if (activeCode.value) return

  const ok = await confirm(
    `将立即触发「${source.name}」同步，采集结果会写入项目趋势数据。`,
    '立即同步',
    { type: 'info', confirmText: '同步' },
  )
  if (!ok) return

  activeCode.value = source.code
  try {
    await triggerSync(source.code)
    toast.success(`已触发「${source.name}」同步`)
    // 同步为后台异步任务，刷新统计与日志以展示最新状态
    await loadData()
  } catch (error) {
    toast.error(`触发同步失败：${getErrorMessage(error)}`)
  } finally {
    activeCode.value = null
  }
}

onMounted(() => {
  void loadData()
})
</script>

<template>
  <div class="max-w-[1400px] mx-auto">
    <PageHeader title="数据源管理" subtitle="管理搜索、社交、评测与自定义数据源">
      <template #actions>
        <AppButton variant="gradient" @click="wizardOpen = true">
          <CloudArrowUpIcon class="w-4 h-4" />上传自定义数据
        </AppButton>
      </template>
    </PageHeader>

    <!-- 刷新失败但仍有旧数据时，保留页面并提示重试 -->
    <div
      v-if="errorMessage && sources.length"
      class="bg-red-50 dark:bg-red-500/10 border border-red-200 dark:border-red-700/40 rounded-lg p-4 flex items-center justify-between mb-6"
    >
      <p class="text-sm text-red-700 dark:text-red-300 flex items-center gap-2">
        <ExclamationTriangleIcon class="w-4 h-4 flex-shrink-0" />{{ errorMessage }}
      </p>
      <button
        class="ml-4 px-3 py-1.5 bg-red-500 hover:bg-red-600 text-white text-xs font-medium rounded-md transition-colors flex-shrink-0"
        @click="loadData"
      >
        重试
      </button>
    </div>

    <!-- 首次加载失败且无任何数据 -->
    <AppCard v-if="!loading && errorMessage && !sources.length" padding="lg">
      <AppEmpty
        :icon="ExclamationTriangleIcon"
        size="lg"
        title="数据源加载失败"
        :description="errorMessage"
      >
        <template #action>
          <AppButton variant="secondary" @click="loadData">
            <ArrowPathIcon class="w-4 h-4" />重新加载
          </AppButton>
        </template>
      </AppEmpty>
    </AppCard>

    <template v-else>
      <!-- 统计卡片 -->
      <div class="grid grid-cols-1 sm:grid-cols-2 xl:grid-cols-4 gap-4 mb-8">
        <template v-if="loading && !stats">
          <AppCard v-for="i in 4" :key="i">
            <AppSkeleton height="12px" width="40%" />
            <AppSkeleton class="mt-4" height="28px" width="60%" />
          </AppCard>
        </template>
        <template v-else>
          <AppCard v-for="card in statCards" :key="card.label">
            <div class="flex items-center justify-between mb-3">
              <span
                class="text-xs font-medium text-neutral-500 dark:text-neutral-400 uppercase tracking-wider"
              >
                {{ card.label }}
              </span>
              <div
                class="w-9 h-9 rounded-lg bg-white dark:bg-neutral-900 ring-1 ring-[color:var(--color-border)] flex items-center justify-center"
              >
                <component :is="card.icon" :class="['w-[18px] h-[18px]', card.iconClass]" />
              </div>
            </div>
            <p class="text-[28px] font-bold text-neutral-900 dark:text-neutral-100 tabular-nums leading-none">
              {{ card.value }}
            </p>
            <p class="text-[11px] text-neutral-400 mt-2">{{ card.hint }}</p>
          </AppCard>
        </template>
      </div>

      <!-- 已连接数据源（按分类分组） -->
      <section class="mb-8">
        <div class="flex items-center justify-between gap-3 mb-3">
          <h2 class="text-base font-semibold text-neutral-900 dark:text-neutral-100">
            已连接数据源
          </h2>
          <span class="text-xs text-neutral-400">{{ enabledSources.length }} 个</span>
        </div>

        <div v-if="loading && !sources.length" class="space-y-3">
          <AppCard v-for="i in 3" :key="i">
            <AppSkeleton height="18px" width="30%" />
            <AppSkeleton class="mt-3" height="12px" width="50%" />
          </AppCard>
        </div>

        <div v-else-if="enabledSources.length" class="space-y-6">
          <div v-for="group in categoryGroups" :key="group.category">
            <div class="flex items-center gap-2 mb-2.5">
              <component :is="group.meta.icon" class="w-4 h-4 text-neutral-400" />
              <h3
                class="text-xs font-semibold uppercase tracking-wider text-neutral-500 dark:text-neutral-400"
              >
                {{ group.meta.label }}
              </h3>
              <span class="text-xs text-neutral-400">· {{ group.sources.length }}</span>
            </div>
            <div class="space-y-3">
              <DataSourceCard
                v-for="source in group.sources"
                :key="source.code"
                mode="connected"
                :source="source"
                :stats="sourceStats(source.code)"
                @configure="openConfig(source)"
                @preview="openPreview(source)"
                @toggle="handleToggle(source)"
                @sync="handleSync(source)"
                @upload="wizardOpen = true"
              />
            </div>
          </div>
        </div>

        <AppCard v-else padding="md">
          <p class="text-sm text-neutral-400 text-center py-4">
            暂无已连接的数据源，可在下方列表启用。
          </p>
        </AppCard>
      </section>

      <!-- 可用数据源 -->
      <section class="mb-8">
        <div class="flex items-center justify-between gap-3 mb-3">
          <h2 class="text-base font-semibold text-neutral-900 dark:text-neutral-100">
            可用数据源
          </h2>
          <span class="text-xs text-neutral-400">{{ availableSources.length }} 个</span>
        </div>

        <div
          v-if="loading && !sources.length"
          class="grid grid-cols-1 sm:grid-cols-2 xl:grid-cols-3 gap-4"
        >
          <AppCard v-for="i in 3" :key="i">
            <AppSkeleton height="18px" width="50%" />
            <AppSkeleton class="mt-3" :rows="2" height="10px" />
          </AppCard>
        </div>

        <div
          v-else-if="availableSources.length"
          class="grid grid-cols-1 sm:grid-cols-2 xl:grid-cols-3 gap-4"
        >
          <DataSourceCard
            v-for="source in availableSources"
            :key="source.code"
            mode="available"
            :source="source"
            @configure="openConfig(source)"
            @preview="openPreview(source)"
            @toggle="handleToggle(source)"
            @upload="wizardOpen = true"
          />
        </div>

        <AppCard v-else padding="md">
          <p class="text-sm text-neutral-400 text-center py-4">全部数据源均已接入。</p>
        </AppCard>
      </section>

      <!-- 实时同步日志 -->
      <SyncLogStream :initial-logs="logs" />
    </template>

    <!-- 配置弹窗、实时试抓弹窗与自定义上传向导 -->
    <DataSourceConfigModal
      :source="configSource"
      :open="configOpen"
      @close="configOpen = false"
      @saved="loadData"
    />
    <CrawlPreviewModal
      :source="previewSource"
      :open="previewOpen"
      :suggested-keywords="projectStore.currentProject?.keywords"
      @close="previewOpen = false"
    />
    <CustomUploadWizard
      :open="wizardOpen"
      @close="wizardOpen = false"
      @uploaded="loadData"
    />
  </div>
</template>
