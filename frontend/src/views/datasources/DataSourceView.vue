<script setup lang="ts">
import { ref, computed, onMounted } from 'vue'
import { useProjectStore } from '@/stores/project'
import { datasourceApi } from '@/api/datasource'
import { useSyncProgress } from '@/composables/useSyncProgress'
import type { DataSourceCategory, DataSourceItem, DataSyncLogItem, SourceStats } from '@/types/datasource'
import PageHeader from '@/components/ui/PageHeader.vue'
import AppButton from '@/components/ui/AppButton.vue'
import AppCard from '@/components/ui/AppCard.vue'
import AppSkeleton from '@/components/ui/AppSkeleton.vue'
import DataSourceCard from '@/components/datasources/DataSourceCard.vue'
import DataSourceConfigModal from '@/components/datasources/DataSourceConfigModal.vue'
import CrawlPreviewModal from '@/components/datasources/CrawlPreviewModal.vue'
import CsvImportModal from '@/components/datasources/CsvImportModal.vue'
import SyncLogsTable from '@/components/datasources/SyncLogsTable.vue'
import { toast } from '@/utils/feedback'
import {
  ArrowPathIcon,
  ArrowUpTrayIcon,
  PlayIcon,
  MagnifyingGlassIcon,
  CircleStackIcon,
  CheckBadgeIcon,
  BoltIcon,
  ExclamationTriangleIcon,
} from '@heroicons/vue/24/outline'

const projectStore = useProjectStore()

const sources = ref<DataSourceItem[]>([])
const stats = ref<SourceStats | null>(null)
const logs = ref<DataSyncLogItem[]>([])
const loading = ref(true)
const logsLoading = ref(false)
const logFilterCode = ref<string>('')

const selectedCategory = ref<'all' | DataSourceCategory>('all')
const searchQuery = ref('')
const selectedProjectId = ref<number | undefined>(undefined)

const testingCodes = ref<Set<string>>(new Set())
const syncingCodes = ref<Set<string>>(new Set())
const collectingAll = ref(false)

const configTarget = ref<DataSourceItem | null>(null)
const previewTarget = ref<DataSourceItem | null>(null)
const showCsvModal = ref(false)

const { connected, active: syncActive, latestEvent, connect } = useSyncProgress((ev) => {
  if (ev.phase === 'done' || ev.phase === 'error') {
    if (ev.sourceCode) {
      syncingCodes.value.delete(ev.sourceCode)
    }
    collectingAll.value = false
    loadLogs()
    loadStats()
    loadSources()
  }
})

const CATEGORIES: Array<{ key: 'all' | DataSourceCategory; label: string }> = [
  { key: 'all',    label: '全部数据源' },
  { key: 'search', label: '搜索引擎' },
  { key: 'social', label: '社交媒体' },
  { key: 'review', label: '产品评测' },
  { key: 'custom', label: '自定义导入' },
]

const filteredSources = computed(() => {
  const q = searchQuery.value.trim().toLowerCase()
  return sources.value.filter((s) => {
    if (selectedCategory.value !== 'all' && s.category !== selectedCategory.value) return false
    if (!q) return true
    return (
      s.name.toLowerCase().includes(q)
      || s.code.toLowerCase().includes(q)
      || (s.description || '').toLowerCase().includes(q)
    )
  })
})

const activeProject = computed(() =>
  projectStore.projectList.find((p) => p.id === selectedProjectId.value) || projectStore.currentProject,
)

const successRate = computed(() => {
  if (!stats.value || stats.value.totalSyncToday === 0) return '—'
  return `${Math.round((stats.value.successToday / stats.value.totalSyncToday) * 100)}%`
})

const healthyCount = computed(() => sources.value.filter((s) => s.enabled && s.status === 'healthy').length)
const enabledCount = computed(() => sources.value.filter((s) => s.enabled).length)

async function loadSources() {
  try {
    sources.value = await datasourceApi.listMy()
  } catch (e: unknown) {
    toast.error(e instanceof Error ? e.message : '加载数据源失败')
  }
}

async function loadStats() {
  try {
    stats.value = await datasourceApi.getStats()
  } catch {
    // 静默容错
  }
}

async function loadLogs() {
  logsLoading.value = true
  try {
    logs.value = await datasourceApi.getSyncLogs({
      code: logFilterCode.value || undefined,
      page: 1,
      size: 15,
    })
  } catch {
    logs.value = []
  } finally {
    logsLoading.value = false
  }
}

async function loadAll() {
  loading.value = true
  try {
    if (!projectStore.projectList.length) {
      await projectStore.fetchList({ size: 20 }).catch(() => {})
    }
    if (!selectedProjectId.value) {
      selectedProjectId.value = projectStore.currentProject?.id || projectStore.projectList[0]?.id
    }
    await Promise.all([loadSources(), loadStats(), loadLogs()])
  } finally {
    loading.value = false
  }
}

async function handleToggle(source: DataSourceItem, enabled: boolean) {
  try {
    const updated = await datasourceApi.setEnabled(source.code, enabled, 'platform')
    const idx = sources.value.findIndex((s) => s.code === source.code)
    if (idx >= 0) sources.value[idx] = updated
    toast.success(`${source.name} 已${enabled ? '启用' : '停用'}`)
  } catch (e: unknown) {
    toast.error(e instanceof Error ? e.message : '切换状态失败')
  }
}

async function handleTest(source: DataSourceItem) {
  testingCodes.value.add(source.code)
  try {
    const res = await datasourceApi.testConnectivity(source.code)
    if (res.healthy) {
      toast.success(`${source.name} 连通正常`)
    } else {
      toast.warning(`${source.name} 连通失败，请检查网络或 API 凭证配置`)
    }
    await loadSources()
  } catch (e: unknown) {
    toast.error(e instanceof Error ? e.message : '连通性测试失败')
  } finally {
    testingCodes.value.delete(source.code)
  }
}

async function handleSyncSingle(source: DataSourceItem) {
  if (!selectedProjectId.value) {
    toast.warning('请先在右上方选择要同步的目标项目')
    return
  }
  syncingCodes.value.add(source.code)
  try {
    const res = await datasourceApi.triggerSync(source.code, { projectId: selectedProjectId.value })
    toast.success(`${source.name} 同步任务已下发（${res.queuedKeywords} 个关键词）`)
    setTimeout(() => {
      syncingCodes.value.delete(source.code)
      loadLogs()
      loadStats()
    }, 3000)
  } catch (e: unknown) {
    syncingCodes.value.delete(source.code)
    toast.error(e instanceof Error ? e.message : '触发同步失败')
  }
}

async function handleCollectAllForProject() {
  if (!selectedProjectId.value) {
    toast.warning('请先选择目标项目')
    return
  }
  collectingAll.value = true
  try {
    await datasourceApi.collectForProject(selectedProjectId.value)
    toast.success('全源爬虫采集任务已启动，可实时观察下方进度')
    setTimeout(() => {
      collectingAll.value = false
      loadLogs()
      loadStats()
    }, 4500)
  } catch (e: unknown) {
    collectingAll.value = false
    toast.error(e instanceof Error ? e.message : '触发全源采集失败')
  }
}

async function handleDownloadTemplate() {
  try {
    await datasourceApi.downloadTemplate()
    toast.success('CSV 模板已下载')
  } catch (e: unknown) {
    toast.error(e instanceof Error ? e.message : '下载失败')
  }
}

function handleConfigSaved(updated: DataSourceItem) {
  const idx = sources.value.findIndex((s) => s.code === updated.code)
  if (idx >= 0) sources.value[idx] = updated
  configTarget.value = null
}

function handleCsvImported() {
  loadLogs()
  loadStats()
  loadSources()
}

onMounted(() => {
  loadAll()
  connect()
})
</script>

<template>
  <div class="max-w-[1400px] mx-auto space-y-6">
    <!-- 页头 -->
    <PageHeader
      title="数据采集中心"
      subtitle="管理多平台市场趋势爬虫、配置加密凭证、实时试抓验证并追踪每日同步日志"
    >
      <template #actions>
        <select
          v-model="selectedProjectId"
          class="h-9 px-3 rounded-md border border-[color:var(--color-border)] bg-[color:var(--color-surface)] text-xs text-neutral-700 dark:text-neutral-200 focus:outline-none focus:border-brand-500 max-w-[200px]"
          title="选择采集目标项目"
        >
          <option v-if="!projectStore.projectList.length" :value="undefined" disabled>暂无项目</option>
          <option v-for="p in projectStore.projectList" :key="p.id" :value="p.id">
            目标项目: {{ p.name }}
          </option>
        </select>

        <AppButton variant="secondary" size="sm" @click="showCsvModal = true">
          <ArrowUpTrayIcon class="w-4 h-4" />导入 CSV
        </AppButton>

        <AppButton
          variant="primary"
          size="sm"
          :loading="collectingAll"
          :disabled="!selectedProjectId"
          @click="handleCollectAllForProject"
        >
          <PlayIcon class="w-4 h-4" />全源采集
        </AppButton>

        <button
          type="button"
          class="w-9 h-9 inline-flex items-center justify-center rounded-md border border-[color:var(--color-border)] text-neutral-500 hover:text-brand-600 hover:border-brand-300 hover:bg-brand-50 dark:hover:bg-brand-500/10 transition-colors"
          title="刷新全部状态"
          @click="loadAll"
        >
          <ArrowPathIcon :class="['w-4 h-4', loading && 'animate-spin']" />
        </button>
      </template>
    </PageHeader>

    <!-- 实时 WebSocket 进度横幅 -->
    <transition name="fade">
      <div
        v-if="syncActive || (latestEvent && latestEvent.phase !== 'done')"
        class="rounded-xl border border-brand-200 dark:border-brand-700/50 bg-brand-50/70 dark:bg-brand-500/10 px-4 py-3.5 flex items-center justify-between gap-4"
      >
        <div class="flex items-center gap-3 min-w-0 flex-1">
          <span class="w-2.5 h-2.5 rounded-full bg-brand-500 animate-pulse flex-shrink-0" />
          <div class="min-w-0 flex-1">
            <div class="flex items-center justify-between gap-2 text-xs font-medium text-brand-900 dark:text-brand-200">
              <span class="truncate">{{ latestEvent?.message || '爬虫任务执行中…' }}</span>
              <span class="tabular-nums flex-shrink-0">{{ latestEvent?.progress ?? 0 }}%</span>
            </div>
            <div class="mt-2 h-1.5 w-full rounded-full bg-brand-200/70 dark:bg-brand-900/60 overflow-hidden">
              <div
                class="h-full rounded-full bg-brand-600 dark:bg-brand-400 transition-all duration-300"
                :style="{ width: `${latestEvent?.progress ?? 10}%` }"
              />
            </div>
          </div>
        </div>
      </div>
    </transition>

    <!-- 顶部 4 指标概览条 -->
    <div class="grid grid-cols-2 lg:grid-cols-4 gap-4">
      <AppCard padding="sm">
        <div class="flex items-center justify-between text-xs text-neutral-500 dark:text-neutral-400">
          <span>健康数据源</span>
          <CircleStackIcon class="w-4 h-4 text-brand-600 dark:text-brand-400" />
        </div>
        <div class="mt-2.5 flex items-baseline gap-1.5">
          <span class="text-2xl font-bold tabular-nums text-neutral-900 dark:text-neutral-100">{{ healthyCount }}</span>
          <span class="text-xs text-neutral-400">/ {{ enabledCount }} 已启用</span>
        </div>
      </AppCard>

      <AppCard padding="sm">
        <div class="flex items-center justify-between text-xs text-neutral-500 dark:text-neutral-400">
          <span>今日同步次数</span>
          <BoltIcon class="w-4 h-4 text-sky-600 dark:text-sky-400" />
        </div>
        <div class="mt-2.5 flex items-baseline gap-2">
          <span class="text-2xl font-bold tabular-nums text-neutral-900 dark:text-neutral-100">
            {{ stats?.totalSyncToday ?? 0 }}
          </span>
          <span class="text-xs text-emerald-600 dark:text-emerald-400 font-medium">成功率 {{ successRate }}</span>
        </div>
      </AppCard>

      <AppCard padding="sm">
        <div class="flex items-center justify-between text-xs text-neutral-500 dark:text-neutral-400">
          <span>今日入库趋势点</span>
          <CheckBadgeIcon class="w-4 h-4 text-emerald-600 dark:text-emerald-400" />
        </div>
        <div class="mt-2.5 flex items-baseline gap-1.5">
          <span class="text-2xl font-bold tabular-nums text-neutral-900 dark:text-neutral-100">
            {{ (stats?.recordsToday ?? 0).toLocaleString() }}
          </span>
          <span class="text-xs text-neutral-400">条</span>
        </div>
      </AppCard>

      <AppCard padding="sm">
        <div class="flex items-center justify-between text-xs text-neutral-500 dark:text-neutral-400">
          <span>实时通道 / 异常源</span>
          <ExclamationTriangleIcon
            :class="[
              'w-4 h-4',
              (stats?.errorSources ?? 0) > 0 ? 'text-red-500' : 'text-neutral-400',
            ]"
          />
        </div>
        <div class="mt-2.5 flex items-center justify-between">
          <span class="text-2xl font-bold tabular-nums text-neutral-900 dark:text-neutral-100">
            {{ stats?.errorSources ?? 0 }}
          </span>
          <span class="inline-flex items-center gap-1.5 text-[11px] text-neutral-500 dark:text-neutral-400">
            <span :class="['w-2 h-2 rounded-full', connected ? 'bg-emerald-500' : 'bg-neutral-400']" />
            {{ connected ? 'WS 已连接' : 'WS 离线' }}
          </span>
        </div>
      </AppCard>
    </div>

    <!-- 分类筛选与搜索 -->
    <div class="flex flex-wrap items-center justify-between gap-3">
      <div class="inline-flex items-center gap-1 p-1 rounded-lg bg-[color:var(--color-surface-muted)] border border-[color:var(--color-border)] overflow-x-auto">
        <button
          v-for="cat in CATEGORIES"
          :key="cat.key"
          type="button"
          :class="[
            'px-3 py-1.5 rounded-md text-xs font-medium transition-all whitespace-nowrap',
            selectedCategory === cat.key
              ? 'bg-[color:var(--color-surface)] text-neutral-900 dark:text-neutral-100 shadow-sm'
              : 'text-neutral-500 hover:text-neutral-800 dark:hover:text-neutral-200',
          ]"
          @click="selectedCategory = cat.key"
        >
          {{ cat.label }}
        </button>
      </div>

      <div class="relative w-full sm:w-64">
        <MagnifyingGlassIcon class="absolute left-3 top-1/2 -translate-y-1/2 w-4 h-4 text-neutral-400 pointer-events-none" />
        <input
          v-model="searchQuery"
          type="text"
          placeholder="搜索数据源名称或编码…"
          class="ds-input pl-9 py-1.5 text-xs"
        />
      </div>
    </div>

    <!-- 数据源卡片网格 -->
    <div v-if="loading && !sources.length" class="grid grid-cols-1 md:grid-cols-2 xl:grid-cols-3 gap-4">
      <AppCard v-for="i in 6" :key="i">
        <AppSkeleton height="18px" width="45%" />
        <AppSkeleton class="mt-3" :rows="2" height="12px" />
        <AppSkeleton class="mt-5" height="32px" />
      </AppCard>
    </div>

    <div v-else class="grid grid-cols-1 md:grid-cols-2 xl:grid-cols-3 gap-4">
      <DataSourceCard
        v-for="source in filteredSources"
        :key="source.code"
        :source="source"
        :testing="testingCodes.has(source.code)"
        :syncing="syncingCodes.has(source.code)"
        @toggle="handleToggle"
        @test="handleTest"
        @sync="handleSyncSingle"
        @preview="previewTarget = $event"
        @configure="configTarget = $event"
        @import-csv="showCsvModal = true"
        @download-template="handleDownloadTemplate"
      />
    </div>

    <!-- 最近同步日志 -->
    <div class="space-y-3 pt-2">
      <div class="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h2 class="text-base font-semibold text-neutral-900 dark:text-neutral-100">采集同步日志</h2>
          <p class="text-xs text-neutral-500 dark:text-neutral-400 mt-0.5">追踪每次爬虫抓取的耗时、写入条数与失败原因</p>
        </div>
        <select
          v-model="logFilterCode"
          class="h-8 px-2.5 rounded-md border border-[color:var(--color-border)] bg-[color:var(--color-surface)] text-xs text-neutral-700 dark:text-neutral-200"
          @change="loadLogs"
        >
          <option value="">全部数据源</option>
          <option v-for="s in sources" :key="s.code" :value="s.code">{{ s.name }}</option>
        </select>
      </div>
      <SyncLogsTable :logs="logs" :sources="sources" :loading="logsLoading" />
    </div>

    <!-- 弹窗层 -->
    <DataSourceConfigModal
      v-if="configTarget"
      :source="configTarget"
      @close="configTarget = null"
      @saved="handleConfigSaved"
    />

    <CrawlPreviewModal
      v-if="previewTarget"
      :source="previewTarget"
      :suggested-keywords="activeProject?.keywords || []"
      @close="previewTarget = null"
    />

    <CsvImportModal
      v-if="showCsvModal"
      :projects="projectStore.projectList"
      :default-project-id="selectedProjectId"
      @close="showCsvModal = false"
      @imported="handleCsvImported"
    />
  </div>
</template>
