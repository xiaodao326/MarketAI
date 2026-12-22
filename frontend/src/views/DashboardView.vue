<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { useUserStore } from '@/stores/user'
import { useProjectStore } from '@/stores/project'
import { usePermission } from '@/composables/usePermission'
import { FEATURES } from '@/config/features'
import { v2get } from '@/api/request'
import type { DataSourceStats } from '@/types/datasource'
import type { Project } from '@/types/project'
import {
  PlusIcon,
  ArrowRightIcon,
  FolderOpenIcon,
  ChartBarIcon,
  LightBulbIcon,
  UserGroupIcon,
  BuildingOffice2Icon,
  ViewColumnsIcon,
  DocumentTextIcon,
  CircleStackIcon,
  TagIcon,
  CheckCircleIcon,
  SparklesIcon,
} from '@heroicons/vue/24/outline'
import { toast } from '@/utils/feedback'
import AppCard from '@/components/ui/AppCard.vue'
import AppButton from '@/components/ui/AppButton.vue'
import AppBadge from '@/components/ui/AppBadge.vue'
import AppEmpty from '@/components/ui/AppEmpty.vue'
import AppSkeleton from '@/components/ui/AppSkeleton.vue'

const router = useRouter()
const userStore = useUserStore()
const projectStore = useProjectStore()
const { canEditContent } = usePermission()

const sourceStats = ref<DataSourceStats | null>(null)
const selectedProjectId = ref<number | null>(null)
const activatingId = ref<number | null>(null)

onMounted(async () => {
  if (projectStore.projectList.length === 0) {
    await projectStore.fetchList({ size: 12 }).catch(() => {})
  }
  const initial = projectStore.currentProject || projectStore.projectList[0]
  if (initial) {
    selectedProjectId.value = initial.id
  }
  if (userStore.isAdmin) {
    v2get<DataSourceStats>('/datasources/stats')
      .then((res) => { sourceStats.value = res })
      .catch(() => {})
  }
})

const recentProjects = computed(() => projectStore.projectList.slice(0, 6))

const activeProject = computed<Project | null>(() => {
  if (selectedProjectId.value != null) {
    const found = projectStore.projectList.find((p) => p.id === selectedProjectId.value)
    if (found) return found
  }
  return projectStore.currentProject || projectStore.projectList[0] || null
})

const stats = computed(() => {
  const list = projectStore.projectList
  return {
    total: projectStore.total || list.length,
    active: list.filter((p) => p.status === 1).length,
    draft: list.filter((p) => p.status === 0).length,
    archived: list.filter((p) => p.status === 2).length,
  }
})

const greeting = computed(() => {
  const h = new Date().getHours()
  if (h < 6) return '夜深了'
  if (h < 12) return '早上好'
  if (h < 14) return '中午好'
  if (h < 18) return '下午好'
  return '晚上好'
})

function statusBadge(status: number): { label: string; tone: 'neutral' | 'success' | 'warning' } {
  switch (status) {
    case 0: return { label: '草稿', tone: 'neutral' }
    case 1: return { label: '活跃', tone: 'success' }
    case 2: return { label: '归档', tone: 'warning' }
    default: return { label: '未知', tone: 'neutral' }
  }
}

const workflowSteps = computed(() => [
  ...(FEATURES.trendDashboard
    ? [{
        step: '01',
        label: '趋势监测',
        desc: '采集并查看多源搜索与社媒热度',
        suffix: '/dashboard',
        icon: ChartBarIcon,
        accent: 'text-brand-600 dark:text-brand-400 bg-brand-50 dark:bg-brand-500/10',
      }]
    : []),
  {
    step: '02',
    label: 'AI 需求洞察',
    desc: '生成痛点、机会与行动建议',
    suffix: '/insights',
    icon: LightBulbIcon,
    accent: 'text-amber-600 dark:text-amber-400 bg-amber-50 dark:bg-amber-500/10',
  },
  {
    step: '03',
    label: '用户画像',
    desc: '提炼目标客群与购买决策特征',
    suffix: '/personas',
    icon: UserGroupIcon,
    accent: 'text-brand-600 dark:text-brand-400 bg-brand-50 dark:bg-brand-500/10',
  },
  {
    step: '04',
    label: '竞品分析',
    desc: '对比功能矩阵与差异化切入点',
    suffix: '/competitors',
    icon: BuildingOffice2Icon,
    accent: 'text-emerald-600 dark:text-emerald-400 bg-emerald-50 dark:bg-emerald-500/10',
  },
])

function handleSelectProject(event: Event) {
  const id = Number((event.target as HTMLSelectElement).value)
  selectedProjectId.value = id
  const found = projectStore.projectList.find((p) => p.id === id)
  if (found) projectStore.switchProject(found)
}

function goToProject(project: Project, suffix = '') {
  projectStore.switchProject(project)
  void router.push(`/projects/${project.id}${suffix}`)
}

function goToActiveStep(suffix: string) {
  if (!activeProject.value) {
    void router.push('/projects')
    return
  }
  goToProject(activeProject.value, suffix)
}

function goCreateProject() {
  void router.push({ path: '/projects', query: { create: '1' } })
}

async function handleActivateProject(project: Project) {
  if (activatingId.value) return
  activatingId.value = project.id
  try {
    await projectStore.update(project.id, { status: 1 })
    toast.success(`项目「${project.name}」已设为活跃`)
  } catch (e) {
    toast.error((e as Error).message || '状态更新失败')
  } finally {
    activatingId.value = null
  }
}
</script>

<template>
  <div class="max-w-[1400px] mx-auto space-y-6">
    <!-- 顶部欢迎行 -->
    <div class="flex flex-wrap items-end justify-between gap-4">
      <div class="min-w-0">
        <div class="inline-flex items-center gap-1.5 text-xs font-medium text-brand-600 dark:text-brand-400 mb-1.5">
          <SparklesIcon class="w-3.5 h-3.5" />
          <span>{{ greeting }}，{{ userStore.userInfo?.nickname || '用户' }}</span>
        </div>
        <h1 class="text-[26px] font-bold tracking-tight text-neutral-900 dark:text-white leading-tight">
          市场洞察工作台
        </h1>
        <p class="text-sm text-neutral-500 dark:text-neutral-400 mt-1">
          按「趋势采集 → AI 洞察 → 用户画像 → 竞品分析 → 报告输出」推进你的市场研究。
        </p>
      </div>
      <div class="flex items-center gap-2.5">
        <AppButton
          v-if="canEditContent"
          variant="gradient"
          @click="goCreateProject"
        >
          <PlusIcon class="w-4 h-4" />新建项目
        </AppButton>
      </div>
    </div>

    <!-- 加载态 -->
    <div v-if="projectStore.loading && !projectStore.projectList.length" class="space-y-4">
      <AppCard padding="lg">
        <AppSkeleton height="20px" width="35%" />
        <AppSkeleton class="mt-4" height="72px" />
      </AppCard>
      <div class="grid grid-cols-1 lg:grid-cols-12 gap-5">
        <AppCard class="lg:col-span-8">
          <AppSkeleton height="18px" width="30%" />
          <AppSkeleton class="mt-4" :rows="4" height="14px" />
        </AppCard>
        <AppCard class="lg:col-span-4">
          <AppSkeleton height="18px" width="40%" />
          <AppSkeleton class="mt-4" :rows="3" height="14px" />
        </AppCard>
      </div>
    </div>

    <!-- 空态：引导创建第一个项目 -->
    <AppCard v-else-if="!projectStore.hasProjects" padding="lg" class="text-center">
      <AppEmpty
        :icon="FolderOpenIcon"
        size="lg"
        title="创建你的第一个分析项目"
        description="输入行业、目标市场和监控关键词后，即可自动采集多平台趋势并生成 AI 洞察报告。"
      >
        <template #action>
          <AppButton v-if="canEditContent" variant="gradient" size="lg" @click="goCreateProject">
            <PlusIcon class="w-4 h-4" />开始第一个项目
          </AppButton>
        </template>
      </AppEmpty>
    </AppCard>

    <!-- 主工作区 -->
    <template v-else>
      <!-- 1. 当前项目分析主流程（清晰的下一步引导） -->
      <AppCard v-if="activeProject" padding="lg" class="relative overflow-hidden">
        <div class="absolute inset-x-0 top-0 h-[3px] bg-brand-gradient" />
        <div class="absolute -top-24 -right-24 w-72 h-72 rounded-full bg-brand-500/10 dark:bg-brand-500/15 blur-3xl pointer-events-none" />

        <div class="relative flex flex-wrap items-start justify-between gap-4 pb-5 border-b border-[color:var(--color-border)]">
          <div class="min-w-0 flex-1">
            <div class="flex items-center gap-2.5 flex-wrap">
              <span class="text-[11px] font-semibold uppercase tracking-wider text-brand-600 dark:text-brand-400">
                当前分析项目
              </span>
              <AppBadge :tone="statusBadge(activeProject.status).tone" dot>
                {{ statusBadge(activeProject.status).label }}
              </AppBadge>
              <AppBadge tone="brand" outline>{{ activeProject.industry }}</AppBadge>
              <span v-if="activeProject.targetMarket" class="text-xs text-neutral-400">
                · {{ activeProject.targetMarket }}
              </span>
            </div>

            <div class="flex items-center gap-3 mt-2 flex-wrap">
              <h2 class="text-lg font-semibold text-neutral-900 dark:text-neutral-100">
                {{ activeProject.name }}
              </h2>
              <select
                v-if="projectStore.projectList.length > 1"
                :value="activeProject.id"
                class="h-8 px-2.5 rounded-md border border-[color:var(--color-border)] bg-[color:var(--color-surface-muted)] text-xs text-neutral-700 dark:text-neutral-200 focus:outline-none focus:border-brand-500"
                aria-label="切换当前工作流项目"
                @change="handleSelectProject"
              >
                <option v-for="p in projectStore.projectList" :key="p.id" :value="p.id">
                  切换项目：{{ p.name }}
                </option>
              </select>
            </div>

            <div v-if="activeProject.keywords?.length" class="flex items-center gap-1.5 flex-wrap mt-2.5">
              <TagIcon class="w-3.5 h-3.5 text-neutral-400 flex-shrink-0" />
              <span
                v-for="kw in activeProject.keywords.slice(0, 6)"
                :key="kw"
                class="px-2 py-0.5 rounded-full bg-[color:var(--color-surface-muted)] text-neutral-600 dark:text-neutral-300 text-[11px]"
              >
                {{ kw }}
              </span>
              <span v-if="activeProject.keywords.length > 6" class="text-[11px] text-neutral-400">
                +{{ activeProject.keywords.length - 6 }}
              </span>
            </div>
          </div>

          <div class="flex items-center gap-2 flex-shrink-0">
            <AppButton
              v-if="canEditContent && activeProject.status !== 1"
              variant="secondary"
              size="sm"
              :loading="activatingId === activeProject.id"
              @click="handleActivateProject(activeProject)"
            >
              <CheckCircleIcon class="w-4 h-4 text-emerald-500" />设为活跃
            </AppButton>
            <AppButton variant="secondary" size="sm" @click="goToActiveStep('/board')">
              <ViewColumnsIcon class="w-4 h-4" />协作看板
            </AppButton>
            <AppButton variant="gradient" size="sm" @click="goToActiveStep('')">
              进入项目概览<ArrowRightIcon class="w-3.5 h-3.5" />
            </AppButton>
          </div>
        </div>

        <!-- 4 步有序工作流卡片 -->
        <div class="relative grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-3.5 pt-5">
          <button
            v-for="item in workflowSteps"
            :key="item.suffix"
            type="button"
            class="group text-left rounded-xl border border-[color:var(--color-border)] bg-[color:var(--color-surface-muted)]/60 dark:bg-white/[0.02] hover:bg-[color:var(--color-surface)] dark:hover:bg-white/[0.05] hover:border-brand-400/60 hover:-translate-y-0.5 hover:shadow-card-hover transition-all duration-200 p-4"
            @click="goToActiveStep(item.suffix)"
          >
            <div class="flex items-center justify-between mb-3">
              <div :class="['w-9 h-9 rounded-lg flex items-center justify-center', item.accent]">
                <component :is="item.icon" class="w-5 h-5" />
              </div>
              <span class="text-[11px] font-mono font-semibold text-neutral-400 group-hover:text-brand-600 dark:group-hover:text-brand-400 transition-colors">
                STEP {{ item.step }}
              </span>
            </div>
            <div class="flex items-center justify-between gap-2">
              <h3 class="text-sm font-semibold text-neutral-900 dark:text-neutral-100">
                {{ item.label }}
              </h3>
              <ArrowRightIcon class="w-3.5 h-3.5 text-neutral-300 dark:text-neutral-600 group-hover:text-brand-500 group-hover:translate-x-0.5 transition-all flex-shrink-0" />
            </div>
            <p class="text-xs text-neutral-500 dark:text-neutral-400 mt-1 leading-relaxed">
              {{ item.desc }}
            </p>
          </button>
        </div>
      </AppCard>

      <!-- 2. 下半区：左侧最近项目 + 右侧工作区与系统状态 -->
      <div class="grid grid-cols-1 lg:grid-cols-12 gap-5 items-start">
        <!-- 最近项目 -->
        <div class="lg:col-span-8 space-y-3">
          <div class="flex items-center justify-between">
            <h2 class="text-base font-semibold text-neutral-900 dark:text-neutral-100">
              最近项目
            </h2>
            <button
              type="button"
              class="inline-flex items-center gap-1 text-xs font-medium text-brand-600 dark:text-brand-400 hover:text-brand-700 dark:hover:text-brand-300 transition-colors"
              @click="router.push('/projects')"
            >
              管理全部 ({{ stats.total }})<ArrowRightIcon class="w-3.5 h-3.5" />
            </button>
          </div>

          <div class="grid grid-cols-1 md:grid-cols-2 gap-3.5">
            <AppCard
              v-for="project in recentProjects"
              :key="project.id"
              hoverable
              padding="md"
              class="group flex flex-col"
              @click="goToProject(project)"
            >
              <div class="flex items-start justify-between gap-2 mb-2">
                <h3 class="font-semibold text-[15px] text-neutral-900 dark:text-neutral-100 truncate group-hover:text-brand-600 dark:group-hover:text-brand-400 transition-colors">
                  {{ project.name }}
                </h3>
                <AppBadge :tone="statusBadge(project.status).tone" dot>
                  {{ statusBadge(project.status).label }}
                </AppBadge>
              </div>
              <div class="flex items-center gap-2 text-xs text-neutral-500 dark:text-neutral-400 mb-3 flex-wrap">
                <AppBadge tone="brand" outline>{{ project.industry }}</AppBadge>
                <span class="truncate">{{ project.targetMarket }}</span>
              </div>
              <div class="mt-auto pt-3 border-t border-[color:var(--color-border)] flex items-center justify-between gap-2 text-xs">
                <span class="text-neutral-400">
                  {{ project.keywords?.length || 0 }} 关键词 · {{ project.competitors?.length || 0 }} 竞品
                </span>
                <div class="flex items-center gap-1.5">
                  <button
                    v-if="canEditContent && project.status !== 1"
                    type="button"
                    class="px-2 py-0.5 rounded-md text-[11px] font-medium text-emerald-700 dark:text-emerald-300 bg-emerald-50 dark:bg-emerald-500/15 hover:bg-emerald-100 dark:hover:bg-emerald-500/25 transition-colors"
                    :disabled="activatingId === project.id"
                    @click.stop="handleActivateProject(project)"
                  >
                    设为活跃
                  </button>
                  <button
                    v-if="FEATURES.trendDashboard"
                    type="button"
                    class="px-2 py-0.5 rounded-md text-[11px] font-medium text-brand-600 dark:text-brand-400 hover:bg-brand-50 dark:hover:bg-brand-500/15 transition-colors"
                    @click.stop="goToProject(project, '/dashboard')"
                  >
                    趋势
                  </button>
                  <button
                    type="button"
                    class="px-2 py-0.5 rounded-md text-[11px] font-medium text-neutral-600 dark:text-neutral-300 hover:bg-[color:var(--color-surface-muted)] dark:hover:bg-white/[0.06] transition-colors"
                    @click.stop="goToProject(project, '/insights')"
                  >
                    洞察
                  </button>
                </div>
              </div>
            </AppCard>
          </div>
        </div>

        <!-- 右侧：精简的工作区概况 + 系统数据源状态 -->
        <div class="lg:col-span-4 space-y-4">
          <h2 class="text-base font-semibold text-neutral-900 dark:text-neutral-100">
            工作区概况
          </h2>

          <!-- 项目状态统计（紧凑 2x2） -->
          <AppCard padding="md">
            <div class="grid grid-cols-2 gap-3">
              <div class="rounded-lg bg-[color:var(--color-surface-muted)]/60 p-3">
                <p class="text-[11px] text-neutral-500 dark:text-neutral-400">全部项目</p>
                <p class="text-xl font-bold text-neutral-900 dark:text-neutral-100 mt-1 tabular-nums">
                  {{ stats.total }}
                </p>
              </div>
              <div class="rounded-lg bg-[color:var(--color-surface-muted)]/60 p-3">
                <p class="text-[11px] text-neutral-500 dark:text-neutral-400">活跃进行中</p>
                <p class="text-xl font-bold text-emerald-600 dark:text-emerald-400 mt-1 tabular-nums">
                  {{ stats.active }}
                </p>
              </div>
              <div class="rounded-lg bg-[color:var(--color-surface-muted)]/60 p-3">
                <p class="text-[11px] text-neutral-500 dark:text-neutral-400">草稿</p>
                <p class="text-xl font-bold text-neutral-700 dark:text-neutral-300 mt-1 tabular-nums">
                  {{ stats.draft }}
                </p>
              </div>
              <div class="rounded-lg bg-[color:var(--color-surface-muted)]/60 p-3">
                <p class="text-[11px] text-neutral-500 dark:text-neutral-400">已归档</p>
                <p class="text-xl font-bold text-amber-600 dark:text-amber-400 mt-1 tabular-nums">
                  {{ stats.archived }}
                </p>
              </div>
            </div>
          </AppCard>

          <!-- 数据源运行状态（管理员专属，唯一入口避免重复） -->
          <AppCard v-if="userStore.isAdmin && sourceStats" padding="md">
            <div class="flex items-start justify-between gap-2 mb-3">
              <div class="flex items-center gap-2">
                <CircleStackIcon class="w-4 h-4 text-brand-600 dark:text-brand-400" />
                <span class="text-sm font-semibold text-neutral-900 dark:text-neutral-100">多源爬虫状态</span>
              </div>
              <AppBadge :tone="sourceStats.errorSourceCount > 0 ? 'warning' : 'success'" dot>
                {{ sourceStats.enabledSourceCount }} 源运行
              </AppBadge>
            </div>
            <div class="flex items-center justify-between text-xs text-neutral-500 dark:text-neutral-400 pb-3 border-b border-[color:var(--color-border)] tabular-nums">
              <span>今日同步 {{ sourceStats.today.syncs }} 次</span>
              <span>写入 {{ sourceStats.today.records.toLocaleString() }} 条</span>
            </div>
            <button
              type="button"
              class="mt-3 w-full inline-flex items-center justify-between text-xs font-medium text-brand-600 dark:text-brand-400 hover:text-brand-700 dark:hover:text-brand-300 transition-colors"
              @click="router.push('/settings/datasources')"
            >
              <span>配置数据源与实时试抓</span>
              <ArrowRightIcon class="w-3.5 h-3.5" />
            </button>
          </AppCard>

          <!-- 报告中心快捷卡片 -->
          <AppCard hoverable padding="md" @click="router.push('/reports')">
            <div class="flex items-center justify-between gap-3">
              <div class="flex items-center gap-3 min-w-0">
                <div class="w-9 h-9 rounded-lg bg-brand-50 dark:bg-brand-500/10 flex items-center justify-center text-brand-600 dark:text-brand-400 flex-shrink-0">
                  <DocumentTextIcon class="w-5 h-5" />
                </div>
                <div class="min-w-0">
                  <p class="text-sm font-semibold text-neutral-900 dark:text-neutral-100">洞察报告中心</p>
                  <p class="text-xs text-neutral-500 dark:text-neutral-400 truncate mt-0.5">
                    汇编、编辑与对外分享市场分析报告
                  </p>
                </div>
              </div>
              <ArrowRightIcon class="w-4 h-4 text-neutral-400 flex-shrink-0" />
            </div>
          </AppCard>
        </div>
      </div>
    </template>
  </div>
</template>
