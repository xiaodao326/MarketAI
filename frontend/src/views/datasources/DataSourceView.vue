<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import type { Component } from 'vue'
import {
  ArrowPathIcon,
  ChartBarIcon,
  CircleStackIcon,
  CloudArrowUpIcon,
  ExclamationTriangleIcon,
  MagnifyingGlassIcon,
  PlayIcon,
  XMarkIcon,
  CommandLineIcon,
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
import { useSyncProgress } from '@/composables/useSyncProgress'
import { useProjectStore } from '@/stores/project'
import { confirm, toast } from '@/utils/feedback'
import type { DataSource, DataSourceCategory, SourceStatsItem } from '@/types/datasource'

const {
  sources,
  stats,
  logs,
  loading,
  loadAll,
  toggleSource,
  triggerSync,
  collectProjectAll,
} = useDataSources()
const projectStore = useProjectStore()

const activeTab = ref<'sources' | 'logs'>('sources')
const statusFilter = ref<'all' | 'enabled' | 'disabled'>('all')
const selectedCategory = ref<'all' | DataSourceCategory>('all')
const searchQuery = ref('')

const errorMessage = ref('')
const configOpen = ref(false)
const configSource = ref<DataSource | null>(null)
const previewOpen = ref(false)
const previewSource = ref<DataSource | null>(null)
const wizardOpen = ref(false)
const activeCode = ref<string | null>(null)
const selectedProjectId = ref<number | undefined>(undefined)
const collectingAll = ref(false)

const {
  connected: wsConnected,
  active: syncActive,
  latestEvent,
  progressPercent,
  dismissBanner,
} = useSyncProgress(() => {
  collectingAll.value = false
  void loadData()
})

const CATEGORY_TABS: Array<{ key: 'all' | DataSourceCategory; label: string }> = [
  { key: 'all', label: '全部分类' },
  { key: 'search', label: '搜索趋势' },
  { key: 'social', label: '社交媒体' },
  { key: 'review', label: '评测平台' },
  { key: 'custom', label: '自定义' },
]

const STATUS_TABS: Array<{ key: 'all' | 'enabled' | 'disabled'; label: string }> = [
  { key: 'all', label: '全部' },
  { key: 'enabled', label: '已启用' },
  { key: 'disabled', label: '未启用' },
]

function matchesFilter(source: DataSource): boolean {
  if (statusFilter.value === 'enabled' && !source.enabled) return false
  if (statusFilter.value === 'disabled' && source.enabled) return false
  if (selectedCategory.value !== 'all' && source.category !== selectedCategory.value) {
    return false
  }
  const q = searchQuery.value.trim().toLowerCase()
  if (!q) return true
  return (
    source.name.toLowerCase().includes(q)
    || source.code.toLowerCase().includes(q)
  )
}

interface StatCard {
  label: string
  value: string | number
  hint: string
  icon: Component
  iconClass: string
}

const totalEnabledCount = computed(() => sources.value.filter((source) => source.enabled).length)

const filteredSources = computed(() => {
  return [...sources.value]
    .filter(matchesFilter)
    .sort((a, b) => Number(b.enabled) - Number(a.enabled))
})

const statCards = computed<StatCard[]>(() => {
  const data = stats.value
  const last7Days = data?.last7Days
  const rawConfidence = Number(last7Days?.avgConfidence)
  const quality =
    last7Days && last7Days.records > 0 && Number.isFinite(rawConfidence) && rawConfidence > 0
      ? `${(rawConfidence * 100).toFixed(1)}%`
      : '—'
  const today = data?.today

  return [
    {
      label: '已启用数据源',
      value: `${data?.enabledSourceCount ?? totalEnabledCount.value} / ${sources.value.length}`,
      hint: '自动或手动采集趋势',
      icon: CircleStackIcon,
      iconClass: 'text-brand-600 dark:text-brand-400',
    },
    {
      label: '今日同步写入',
      value: (today?.records ?? 0).toLocaleString(),
      hint: `成功 ${today?.success ?? 0} 次 · 失败 ${today?.failed ?? 0} 次`,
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
      label: '异常源',
      value: data?.errorSourceCount ?? 0,
      hint: '需排查凭据或限流',
      icon: ExclamationTriangleIcon,
      iconClass: (data?.errorSourceCount ?? 0) > 0 ? 'text-red-600 dark:text-red-400' : 'text-neutral-400',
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
    await loadData()
  } catch (error) {
    toast.error(`触发同步失败：${getErrorMessage(error)}`)
  } finally {
    activeCode.value = null
  }
}

async function handleCollectAll(): Promise<void> {
  if (!selectedProjectId.value || collectingAll.value) return
  collectingAll.value = true
  try {
    await collectProjectAll(selectedProjectId.value)
    toast.success('已触发全源爬虫采集，进度将在上方实时推送')
    setTimeout(() => {
      collectingAll.value = false
      void loadData()
    }, 5000)
  } catch (error) {
    collectingAll.value = false
    toast.error(`触发采集失败：${getErrorMessage(error)}`)
  }
}

onMounted(async () => {
  if (!projectStore.projectList.length) {
    await projectStore.fetchList({ size: 20 }).catch(() => {})
  }
  if (!selectedProjectId.value) {
    selectedProjectId.value = projectStore.currentProject?.id || projectStore.projectList[0]?.id
  }
  void loadData()
})
</script>

<template>
  <div class="max-w-[1360px] mx-auto">
    <PageHeader title="数据源管理" subtitle="统一管理多平台爬虫连接器、加密凭据、实时试抓与同步日志">
      <template #actions>
        <AppButton variant="secondary" size="sm" @click="wizardOpen = true">
          <CloudArrowUpIcon class="w-4 h-4" />上传自定义数据
        </AppButton>
        <button
          type="button"
          class="w-9 h-9 inline-flex items-center justify-center rounded-md border border-[color:var(--color-border)] text-neutral-500 hover:text-brand-600 hover:border-brand-300 hover:bg-brand-50 dark:hover:bg-brand-500/10 transition-colors"
          title="刷新状态"
          @click="loadData"
        >
          <ArrowPathIcon :class="['w-4 h-4', loading && 'animate-spin']" />
        </button>
      </template>
    </PageHeader>

    <!-- 实时 WebSocket 同步进度横幅 -->
    <div
      v-if="syncActive || latestEvent"
      :class="[
        'mb-5 rounded-xl border px-4 py-3 flex items-center justify-between gap-4 transition-all',
        latestEvent?.type === 'sync_failed'
          ? 'border-red-200 dark:border-red-700/40 bg-red-50/70 dark:bg-red-500/10 text-red-700 dark:text-red-300'
          : 'border-brand-200 dark:border-brand-700/40 bg-brand-50/60 dark:bg-brand-500/10 text-brand-900 dark:text-brand-200',
      ]"
    >
      <div class="flex items-center gap-3 min-w-0 flex-1">
        <span
          :class="[
            'w-2.5 h-2.5 rounded-full flex-shrink-0',
            syncActive
              ? 'bg-brand-500 animate-pulse'
              : latestEvent?.type === 'sync_failed'
                ? 'bg-red-500'
                : 'bg-emerald-500',
          ]"
        />
        <div class="min-w-0 flex-1">
          <div class="flex items-center justify-between gap-2 text-xs font-medium">
            <span class="truncate">
              {{ latestEvent?.sourceCode ? `[${latestEvent.sourceCode}] ` : '' }}
              {{ latestEvent?.message || (syncActive ? '多源爬虫采集中…' : '采集同步完成') }}
            </span>
            <span class="tabular-nums flex-shrink-0">{{ progressPercent }}%</span>
          </div>
          <div class="mt-1.5 h-1.5 w-full rounded-full bg-black/10 dark:bg-white/10 overflow-hidden">
            <div
              :class="[
                'h-full rounded-full transition-all duration-300',
                latestEvent?.type === 'sync_failed' ? 'bg-red-500' : 'bg-brand-600 dark:bg-brand-400',
              ]"
              :style="{ width: `${progressPercent}%` }"
            />
          </div>
        </div>
      </div>
      <button
        v-if="!syncActive"
        type="button"
        class="p-1 rounded hover:bg-black/5 dark:hover:bg-white/10"
        aria-label="关闭进度条"
        @click="dismissBanner"
      >
        <XMarkIcon class="w-4 h-4" />
      </button>
    </div>

    <!-- 刷新失败但仍有旧数据 -->
    <div
      v-if="errorMessage && sources.length"
      class="bg-red-50 dark:bg-red-500/10 border border-red-200 dark:border-red-700/40 rounded-xl p-4 flex items-center justify-between mb-5"
    >
      <p class="text-sm text-red-700 dark:text-red-300 flex items-center gap-2">
        <ExclamationTriangleIcon class="w-4 h-4 flex-shrink-0" />{{ errorMessage }}
      </p>
      <button
        type="button"
        class="ml-4 px-3 py-1.5 bg-red-500 hover:bg-red-600 text-white text-xs font-medium rounded-md transition-colors flex-shrink-0"
        @click="loadData"
      >
        重试
      </button>
    </div>

    <!-- 首次加载失败 -->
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
      <!-- Cloudflare 风格无缝 4 栏指标带 -->
      <div class="grid grid-cols-2 xl:grid-cols-4 divide-y xl:divide-y-0 divide-x divide-[color:var(--color-border)] border border-[color:var(--color-border)] rounded-lg bg-[color:var(--color-surface)] overflow-hidden mb-6">
        <template v-if="loading && !stats">
          <div v-for="i in 4" :key="i" class="p-4">
            <AppSkeleton height="12px" width="40%" />
            <AppSkeleton class="mt-3" height="24px" width="55%" />
          </div>
        </template>
        <template v-else>
          <div v-for="card in statCards" :key="card.label" class="p-4 sm:px-5 hover:bg-[color:var(--color-canvas)] transition-colors">
            <div class="flex items-center justify-between gap-2">
              <span class="text-xs font-medium text-neutral-500 dark:text-neutral-400">{{ card.label }}</span>
              <component :is="card.icon" :class="['w-4 h-4 flex-shrink-0', card.iconClass]" />
            </div>
            <p class="text-2xl font-bold text-neutral-900 dark:text-white tabular-nums mt-2 leading-none">
              {{ card.value }}
            </p>
            <p class="text-[11px] text-neutral-400 mt-1.5 truncate">{{ card.hint }}</p>
          </div>
        </template>
      </div>

      <!-- 主工作区 Tabs + 快捷全源采集触发器 -->
      <div class="flex flex-wrap items-center justify-between gap-3 pb-4 mb-5 border-b border-[color:var(--color-border)]">
        <div class="inline-flex items-center gap-1 p-1 rounded-lg bg-[color:var(--color-surface-muted)] border border-[color:var(--color-border)]">
          <button
            type="button"
            :class="[
              'inline-flex items-center gap-1.5 px-3 py-1.5 rounded-md text-xs font-medium transition-all',
              activeTab === 'sources'
                ? 'bg-[color:var(--color-surface)] text-neutral-900 dark:text-neutral-100 shadow-sm'
                : 'text-neutral-500 hover:text-neutral-800 dark:hover:text-neutral-200',
            ]"
            @click="activeTab = 'sources'"
          >
            <CircleStackIcon class="w-3.5 h-3.5" />
            <span>数据源列表</span>
            <span class="text-[10px] px-1.5 py-0.2 rounded-full bg-brand-50 dark:bg-brand-500/15 text-brand-600 dark:text-brand-300 tabular-nums">
              {{ sources.length }}
            </span>
          </button>
          <button
            type="button"
            :class="[
              'inline-flex items-center gap-1.5 px-3 py-1.5 rounded-md text-xs font-medium transition-all',
              activeTab === 'logs'
                ? 'bg-[color:var(--color-surface)] text-neutral-900 dark:text-neutral-100 shadow-sm'
                : 'text-neutral-500 hover:text-neutral-800 dark:hover:text-neutral-200',
            ]"
            @click="activeTab = 'logs'"
          >
            <CommandLineIcon class="w-3.5 h-3.5" />
            <span>同步日志</span>
            <span class="text-[10px] px-1.5 py-0.2 rounded-full bg-neutral-200/70 dark:bg-neutral-700 text-neutral-600 dark:text-neutral-300 tabular-nums">
              {{ logs.length }}
            </span>
          </button>
        </div>

        <!-- 右侧：选择项目触发一键全源采集 + WS 状态 -->
        <div class="flex items-center gap-2.5 flex-wrap">
          <span class="hidden md:inline-flex items-center gap-1.5 text-[11px] text-neutral-400">
            <span :class="['w-2 h-2 rounded-full', wsConnected ? 'bg-emerald-500' : 'bg-neutral-400']" />
            {{ wsConnected ? '实时通道在线' : '通道离线' }}
          </span>
          <div v-if="projectStore.projectList.length" class="flex items-center gap-2 flex-nowrap">
            <select
              v-model="selectedProjectId"
              class="h-8 px-2.5 rounded-md border border-[color:var(--color-border)] bg-[color:var(--color-surface)] text-xs text-neutral-700 dark:text-neutral-200 focus:outline-none focus:border-brand-500 w-[180px] truncate"
              title="选择一键采集的目标项目"
            >
              <option v-for="p in projectStore.projectList" :key="p.id" :value="p.id">
                项目：{{ p.name }}
              </option>
            </select>
            <AppButton
              v-if="selectedProjectId"
              variant="primary"
              size="sm"
              class="whitespace-nowrap flex-shrink-0"
              :loading="collectingAll"
              @click="handleCollectAll"
            >
              <PlayIcon class="w-3.5 h-3.5" />一键全源采集
            </AppButton>
          </div>
        </div>
      </div>

      <!-- TAB 1: 数据源配置列表 -->
      <template v-if="activeTab === 'sources'">
        <!-- 筛选条：状态 + 分类 + 搜索 -->
        <div class="flex flex-wrap items-center justify-between gap-3 mb-5">
          <div class="flex flex-wrap items-center gap-2">
            <div class="inline-flex items-center p-0.5 rounded-md bg-[color:var(--color-surface-muted)] border border-[color:var(--color-border)]">
              <button
                v-for="st in STATUS_TABS"
                :key="st.key"
                type="button"
                :class="[
                  'px-2.5 py-1 rounded text-xs font-medium transition-all',
                  statusFilter === st.key
                    ? 'bg-[color:var(--color-surface)] text-neutral-900 dark:text-neutral-100 shadow-xs'
                    : 'text-neutral-500 hover:text-neutral-800 dark:hover:text-neutral-200',
                ]"
                @click="statusFilter = st.key"
              >
                {{ st.label }}
              </button>
            </div>

            <div class="flex items-center gap-1 overflow-x-auto">
              <button
                v-for="tab in CATEGORY_TABS"
                :key="tab.key"
                type="button"
                :class="[
                  'px-2.5 py-1 rounded-full text-xs font-medium transition-colors whitespace-nowrap',
                  selectedCategory === tab.key
                    ? 'bg-brand-50 text-brand-700 dark:bg-brand-500/15 dark:text-brand-300'
                    : 'text-neutral-500 hover:bg-[color:var(--color-surface-muted)] hover:text-neutral-800 dark:hover:text-neutral-200',
                ]"
                @click="selectedCategory = tab.key"
              >
                {{ tab.label }}
              </button>
            </div>
          </div>

          <div class="relative w-full sm:w-56">
            <MagnifyingGlassIcon class="absolute left-3 top-1/2 -translate-y-1/2 w-4 h-4 text-neutral-400 pointer-events-none" />
            <input
              v-model="searchQuery"
              type="text"
              placeholder="搜索数据源…"
              class="w-full pl-9 pr-3 py-1.5 rounded-md border border-[color:var(--color-border)] bg-[color:var(--color-surface)] text-xs text-neutral-900 dark:text-neutral-100 focus:outline-none focus:border-brand-500 focus:ring-2 focus:ring-brand-500/15"
            >
          </div>
        </div>

        <!-- 统一卡片网格（已启用优先排列） -->
        <div
          v-if="loading && !sources.length"
          class="grid grid-cols-1 md:grid-cols-2 xl:grid-cols-3 gap-4"
        >
          <AppCard v-for="i in 6" :key="i">
            <AppSkeleton height="18px" width="50%" />
            <AppSkeleton class="mt-3" :rows="2" height="10px" />
          </AppCard>
        </div>

        <div
          v-else-if="filteredSources.length"
          class="grid grid-cols-1 md:grid-cols-2 xl:grid-cols-3 gap-4"
        >
          <DataSourceCard
            v-for="source in filteredSources"
            :key="source.code"
            :source="source"
            :stats="sourceStats(source.code)"
            :busy="activeCode === source.code"
            @configure="openConfig(source)"
            @preview="openPreview(source)"
            @toggle="handleToggle(source)"
            @sync="handleSync(source)"
            @upload="wizardOpen = true"
          />
        </div>

        <AppCard v-else padding="lg">
          <AppEmpty
            :icon="CircleStackIcon"
            title="没有匹配的数据源"
            description="试试切换状态筛选或清空搜索关键词。"
          />
        </AppCard>
      </template>

      <!-- TAB 2: 实时同步日志 -->
      <template v-else>
        <SyncLogStream :initial-logs="logs" />
      </template>
    </template>

    <!-- 弹窗 -->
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
