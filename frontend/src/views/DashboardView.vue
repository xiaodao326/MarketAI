<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { useUserStore } from '@/stores/user'
import { useProjectStore } from '@/stores/project'
import { datasourceApi } from '@/api/datasource'
import type { DataSourceItem, SourceStats } from '@/types/datasource'
import {
  PlusIcon, ArrowRightIcon, FolderIcon, FolderOpenIcon, ArchiveBoxIcon, PencilSquareIcon,
  ChartBarIcon, LightBulbIcon, UserGroupIcon, BuildingOffice2Icon, CircleStackIcon,
} from '@heroicons/vue/24/outline'
import type { Project } from '@/types/project'
import AppCard from '@/components/ui/AppCard.vue'
import AppButton from '@/components/ui/AppButton.vue'
import AppBadge from '@/components/ui/AppBadge.vue'
import AppEmpty from '@/components/ui/AppEmpty.vue'
import AppSkeleton from '@/components/ui/AppSkeleton.vue'

const router = useRouter()
const userStore = useUserStore()
const projectStore = useProjectStore()

const sources = ref<DataSourceItem[]>([])
const sourceStats = ref<SourceStats | null>(null)

onMounted(() => {
  if (projectStore.projectList.length === 0) {
    projectStore.fetchList({ size: 6 }).catch(() => {})
  }
  datasourceApi.listMy().then((res) => { sources.value = res }).catch(() => {})
  datasourceApi.getStats().then((res) => { sourceStats.value = res }).catch(() => {})
})

const recentProjects = computed(() => projectStore.projectList.slice(0, 6))
const primaryProject = computed(() => projectStore.currentProject || projectStore.projectList[0] || null)

const stats = computed(() => {
  const list = projectStore.projectList
  return {
    total:    projectStore.total || list.length,
    active:   list.filter((p) => p.status === 1).length,
    draft:    list.filter((p) => p.status === 0).length,
    archived: list.filter((p) => p.status === 2).length,
  }
})

const healthySourcesCount = computed(() => sources.value.filter((s) => s.enabled && s.status === 'healthy').length)
const enabledSourcesCount = computed(() => sources.value.filter((s) => s.enabled).length)

const greeting = computed(() => {
  const h = new Date().getHours()
  if (h < 6)  return '夜深了'
  if (h < 12) return '早上好'
  if (h < 14) return '中午好'
  if (h < 18) return '下午好'
  return '晚上好'
})

const statusBadge = (status: number): { label: string; tone: 'neutral' | 'success' | 'warning' } => {
  switch (status) {
    case 0: return { label: '草稿', tone: 'neutral' }
    case 1: return { label: '活跃', tone: 'success' }
    case 2: return { label: '归档', tone: 'warning' }
    default: return { label: '未知', tone: 'neutral' }
  }
}

function goToDetail(project: Project) {
  projectStore.switchProject(project)
  router.push(`/projects/${project.id}`)
}

function goToCapability(suffix: string) {
  if (suffix === '/datasources') {
    router.push('/datasources')
    return
  }
  if (primaryProject.value) {
    projectStore.switchProject(primaryProject.value)
    router.push(`/projects/${primaryProject.value.id}${suffix}`)
  } else {
    router.push('/projects')
  }
}

const STAT_CARDS = computed(() => [
  { key: 'total',    label: '全部项目', value: stats.value.total,    icon: FolderIcon,       iconColor: 'text-brand-600 dark:text-brand-400',   iconBg: 'bg-brand-50 dark:bg-brand-500/15' },
  { key: 'active',   label: '活跃中',   value: stats.value.active,   icon: FolderOpenIcon,   iconColor: 'text-emerald-600 dark:text-emerald-400', iconBg: 'bg-emerald-50 dark:bg-emerald-500/15' },
  { key: 'draft',    label: '草稿',     value: stats.value.draft,    icon: PencilSquareIcon, iconColor: 'text-sky-600 dark:text-sky-400',       iconBg: 'bg-sky-50 dark:bg-sky-500/15' },
  { key: 'archived', label: '已归档',   value: stats.value.archived, icon: ArchiveBoxIcon,   iconColor: 'text-amber-600 dark:text-amber-400',   iconBg: 'bg-amber-50 dark:bg-amber-500/15' },
])

const FEATURE_SHORTCUTS = [
  { label: '数据采集中心', suffix: '/datasources', icon: CircleStackIcon,     iconColor: 'text-brand-600 dark:text-brand-400',     iconBg: 'bg-brand-50 dark:bg-brand-500/15',     desc: '多源爬虫 / 试抓 / CSV' },
  { label: '趋势仪表盘',   suffix: '/dashboard',   icon: ChartBarIcon,        iconColor: 'text-sky-600 dark:text-sky-400',         iconBg: 'bg-sky-50 dark:bg-sky-500/15',         desc: '搜索热度 / 社媒讨论' },
  { label: 'AI 需求洞察',  suffix: '/insights',    icon: LightBulbIcon,       iconColor: 'text-amber-600 dark:text-amber-400',     iconBg: 'bg-amber-50 dark:bg-amber-500/15',     desc: '痛点 / 机会 / 风险' },
  { label: '用户画像',     suffix: '/personas',    icon: UserGroupIcon,       iconColor: 'text-cyan-600 dark:text-cyan-400',       iconBg: 'bg-cyan-50 dark:bg-cyan-500/15',       desc: '目标用户与决策参数' },
  { label: '竞品分析',     suffix: '/competitors', icon: BuildingOffice2Icon, iconColor: 'text-emerald-600 dark:text-emerald-400', iconBg: 'bg-emerald-50 dark:bg-emerald-500/15', desc: '对比矩阵 / 差异化' },
]
</script>

<template>
  <div class="max-w-[1400px] mx-auto space-y-7">
    <!-- 欢迎横栏 -->
    <div class="flex flex-wrap items-end justify-between gap-4">
      <div class="min-w-0">
        <p class="text-xs font-semibold uppercase tracking-wider text-brand-600 dark:text-brand-400 mb-1">
          {{ greeting }}
        </p>
        <h1 class="text-[26px] font-bold tracking-tight text-neutral-900 dark:text-neutral-100 leading-tight">
          {{ userStore.userInfo?.nickname || '用户' }}，欢迎回到 MarketAI
        </h1>
        <p class="text-sm text-neutral-500 dark:text-neutral-400 mt-1.5">
          管理你的市场分析项目与多源爬虫，获取 AI 驱动的需求洞察与竞品情报。
        </p>
      </div>
      <div class="flex items-center gap-2.5">
        <AppButton variant="secondary" @click="router.push('/datasources')">
          <CircleStackIcon class="w-4 h-4" />数据采集中心
        </AppButton>
        <AppButton
          v-if="projectStore.hasProjects"
          variant="primary"
          @click="router.push('/projects')"
        >
          <PlusIcon class="w-4 h-4" />新建项目
        </AppButton>
      </div>
    </div>

    <!-- 多源爬虫状态摘要条 -->
    <div
      v-if="sources.length"
      class="rounded-xl bg-[color:var(--color-surface)] border border-[color:var(--color-border)] shadow-card px-5 py-3.5 flex flex-wrap items-center justify-between gap-4"
    >
      <div class="flex items-center gap-3 min-w-0">
        <div class="w-9 h-9 rounded-lg bg-brand-50 dark:bg-brand-500/15 flex items-center justify-center text-brand-600 dark:text-brand-400 flex-shrink-0">
          <CircleStackIcon class="w-5 h-5" />
        </div>
        <div class="min-w-0">
          <div class="flex items-center gap-2 flex-wrap">
            <span class="text-sm font-semibold text-neutral-900 dark:text-neutral-100">多源爬虫运行概览</span>
            <AppBadge tone="success" dot size="sm">{{ healthySourcesCount }} / {{ enabledSourcesCount }} 源健康</AppBadge>
          </div>
          <p class="text-xs text-neutral-500 dark:text-neutral-400 mt-0.5">
            今日同步 {{ sourceStats?.totalSyncToday ?? 0 }} 次 · 入库 {{ (sourceStats?.recordsToday ?? 0).toLocaleString() }} 条趋势数据
          </p>
        </div>
      </div>
      <button
        type="button"
        class="inline-flex items-center gap-1 text-xs font-medium text-brand-600 dark:text-brand-400 hover:text-brand-700 dark:hover:text-brand-300 transition-colors"
        @click="router.push('/datasources')"
      >
        配置与实时试抓<ArrowRightIcon class="w-3.5 h-3.5" />
      </button>
    </div>

    <!-- 加载态 -->
    <div v-if="projectStore.loading && !projectStore.projectList.length" class="space-y-4">
      <div class="grid grid-cols-2 sm:grid-cols-4 gap-4">
        <AppCard v-for="i in 4" :key="i">
          <AppSkeleton height="12px" width="40%" />
          <AppSkeleton class="mt-3" height="28px" width="60%" />
        </AppCard>
      </div>
      <div class="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-3 gap-4">
        <AppCard v-for="i in 3" :key="i">
          <AppSkeleton height="16px" width="70%" />
          <AppSkeleton class="mt-3" height="12px" width="40%" />
          <AppSkeleton class="mt-4" :rows="2" height="10px" />
        </AppCard>
      </div>
    </div>

    <!-- 空态 -->
    <AppCard v-else-if="!projectStore.hasProjects" padding="lg" class="text-center">
      <AppEmpty
        :icon="FolderOpenIcon"
        size="lg"
        title="创建你的第一个分析项目"
        description="输入目标市场关键词，MarketAI 将自动通过多平台爬虫抓取市场趋势、分析竞品格局并生成深度需求洞察报告。"
      >
        <template #action>
          <AppButton variant="primary" size="lg" @click="router.push('/projects')">
            <PlusIcon class="w-4 h-4" />开始第一个项目
          </AppButton>
        </template>
      </AppEmpty>
    </AppCard>

    <!-- 主内容 -->
    <template v-else>
      <!-- 统计卡片 -->
      <div class="grid grid-cols-2 lg:grid-cols-4 gap-4">
        <AppCard v-for="s in STAT_CARDS" :key="s.key" padding="sm">
          <div class="flex items-center justify-between">
            <p class="text-xs font-medium text-neutral-500 dark:text-neutral-400">{{ s.label }}</p>
            <div :class="['w-8 h-8 rounded-lg flex items-center justify-center', s.iconBg]">
              <component :is="s.icon" :class="['w-4 h-4', s.iconColor]" />
            </div>
          </div>
          <p class="text-3xl font-bold text-neutral-900 dark:text-neutral-100 mt-3 tabular-nums leading-none">{{ s.value }}</p>
        </AppCard>
      </div>

      <!-- 最近项目 -->
      <div>
        <div class="flex items-end justify-between mb-4">
          <div>
            <h2 class="text-base font-semibold text-neutral-900 dark:text-neutral-100 tracking-tight">最近项目</h2>
            <p class="text-xs text-neutral-500 dark:text-neutral-400 mt-0.5">点击项目卡片进入分析工作流</p>
          </div>
          <button
            type="button"
            class="inline-flex items-center gap-1 text-xs font-medium text-brand-600 dark:text-brand-400 hover:text-brand-700 dark:hover:text-brand-300 transition-colors"
            @click="router.push('/projects')"
          >
            查看全部<ArrowRightIcon class="w-3.5 h-3.5" />
          </button>
        </div>
        <div class="grid grid-cols-1 md:grid-cols-2 xl:grid-cols-3 gap-4">
          <AppCard
            v-for="project in recentProjects"
            :key="project.id"
            hoverable
            @click="goToDetail(project)"
          >
            <div class="flex items-start justify-between mb-3 gap-2">
              <h3 class="font-semibold text-neutral-900 dark:text-neutral-100 truncate flex-1 text-[15px]">{{ project.name }}</h3>
              <AppBadge :tone="statusBadge(project.status).tone" dot size="sm">{{ statusBadge(project.status).label }}</AppBadge>
            </div>
            <div class="flex items-center gap-2 mb-4 flex-wrap">
              <AppBadge tone="brand" outline size="sm">{{ project.industry }}</AppBadge>
              <span class="text-xs text-neutral-400 truncate">{{ project.targetMarket }}</span>
            </div>
            <div class="pt-3 border-t border-[color:var(--color-border)] flex items-center justify-between text-xs text-neutral-500 dark:text-neutral-400">
              <span>{{ project.keywords?.length || 0 }} 关键词 · {{ project.competitors?.length || 0 }} 竞品</span>
              <span class="tabular-nums">{{ new Date(project.createdAt).toLocaleDateString('zh-CN') }}</span>
            </div>
          </AppCard>
        </div>
      </div>

      <!-- 能力快捷入口 (可点击直达) -->
      <div>
        <div class="mb-4">
          <h2 class="text-base font-semibold text-neutral-900 dark:text-neutral-100 tracking-tight">核心工作流入口</h2>
          <p class="text-xs text-neutral-500 dark:text-neutral-400 mt-0.5">
            点击直达对应模块{{ primaryProject ? `（默认关联「${primaryProject.name}」）` : '' }}
          </p>
        </div>
        <div class="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-5 gap-3">
          <AppCard
            v-for="f in FEATURE_SHORTCUTS"
            :key="f.label"
            hoverable
            padding="sm"
            @click="goToCapability(f.suffix)"
          >
            <div class="flex items-center gap-3">
              <div :class="['w-10 h-10 rounded-lg flex items-center justify-center flex-shrink-0', f.iconBg]">
                <component :is="f.icon" :class="['w-5 h-5', f.iconColor]" />
              </div>
              <div class="min-w-0">
                <p class="text-sm font-semibold text-neutral-900 dark:text-neutral-100 truncate">{{ f.label }}</p>
                <p class="text-xs text-neutral-500 dark:text-neutral-400 truncate mt-0.5">{{ f.desc }}</p>
              </div>
            </div>
          </AppCard>
        </div>
      </div>
    </template>
  </div>
</template>
