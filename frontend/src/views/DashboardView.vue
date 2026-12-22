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
  ArrowUpRightIcon,
  FolderOpenIcon,
  ChartBarIcon,
  LightBulbIcon,
  UserGroupIcon,
  BuildingOffice2Icon,
  ViewColumnsIcon,
  DocumentTextIcon,
  CircleStackIcon,
  CheckCircleIcon,
} from '@heroicons/vue/24/outline'
import AppButton from '@/components/ui/AppButton.vue'
import AppBadge from '@/components/ui/AppBadge.vue'
import AppEmpty from '@/components/ui/AppEmpty.vue'
import AppSkeleton from '@/components/ui/AppSkeleton.vue'
import { toast } from '@/utils/feedback'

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
        tag: 'COLLECT & TRACK',
        label: '多源趋势监测',
        desc: '并发抓取百度、微博、知乎、Reddit 等真实热度，实时捕捉异常波动与关键词排行。',
        suffix: '/dashboard',
        icon: ChartBarIcon,
      }]
    : []),
  {
    step: '02',
    tag: 'AI INSIGHTS',
    label: 'AI 需求洞察',
    desc: '基于市场趋势与行业语境，一键拆解核心痛点、机会窗口、潜在风险与行动建议。',
    suffix: '/insights',
    icon: LightBulbIcon,
  },
  {
    step: '03',
    tag: 'AUDIENCE',
    label: '目标用户画像',
    desc: '自动提炼 3–5 个典型决策客群画像，涵盖付费意愿、预算区间与代表性引言。',
    suffix: '/personas',
    icon: UserGroupIcon,
  },
  {
    step: '04',
    tag: 'COMPETITION',
    label: '竞品格局分析',
    desc: '构建竞品功能对比矩阵，识别市场空白与产品差异化切入方向。',
    suffix: '/competitors',
    icon: BuildingOffice2Icon,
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
  <div class="w-full">
    <!-- ====== BAND 1: Cloudflare 式全宽非对称点阵 Hero 区块 ====== -->
    <section class="relative bg-[color:var(--color-surface)] bg-cf-dots border-b border-[color:var(--color-border)]">
      <div class="max-w-[1360px] mx-auto px-4 sm:px-6 lg:px-8 py-10 lg:py-12">
        <div class="grid grid-cols-1 lg:grid-cols-12 gap-8 lg:gap-10 items-center">
          <!-- 左 7 列：强对比排版主视觉 + 清晰主行动入口 -->
          <div class="lg:col-span-7 space-y-5">
            <div class="inline-flex items-center gap-2 px-2.5 py-1 rounded bg-brand-50 dark:bg-brand-500/15 border border-brand-200/80 dark:border-brand-500/30">
              <span class="w-1.5 h-1.5 rounded-full bg-brand-500 animate-pulse" />
              <span class="text-[11px] font-mono font-semibold uppercase tracking-[0.12em] text-brand-700 dark:text-brand-300">
                MARKET INTELLIGENCE · {{ greeting }}，{{ userStore.userInfo?.nickname || '用户' }}
              </span>
            </div>

            <h1 class="text-3xl sm:text-[40px] font-bold tracking-[-0.03em] leading-[1.12] text-neutral-900 dark:text-white">
              将分散的市场信号，<br class="hidden sm:inline" />
              转化为<span class="text-brand-500">可执行的增长决策</span>
            </h1>

            <p class="text-[15px] text-neutral-600 dark:text-neutral-400 max-w-xl leading-relaxed">
              <template v-if="activeProject">
                当前聚焦分析项目「<strong class="font-semibold text-neutral-900 dark:text-neutral-100">{{ activeProject.name }}</strong>」，持续追踪
                {{ activeProject.keywords?.length || 0 }} 个核心关键词与 {{ activeProject.competitors?.length || 0 }} 个竞品动态。
              </template>
              <template v-else>
                集成多平台真实爬虫趋势监测、AI 需求洞察、目标用户画像与竞品矩阵，一站式完成市场研究与报告交付。
              </template>
            </p>

            <div class="flex flex-wrap items-center gap-3 pt-1">
              <AppButton
                v-if="activeProject"
                variant="primary"
                size="lg"
                @click="goToActiveStep(FEATURES.trendDashboard ? '/dashboard' : '')"
              >
                <span>进入趋势监测</span>
                <ArrowRightIcon class="w-4 h-4" />
              </AppButton>
              <AppButton
                v-else-if="canEditContent"
                variant="primary"
                size="lg"
                @click="goCreateProject"
              >
                <PlusIcon class="w-4 h-4" />创建第一个项目
              </AppButton>

              <AppButton
                v-if="activeProject && canEditContent"
                variant="secondary"
                size="lg"
                @click="goCreateProject"
              >
                <PlusIcon class="w-4 h-4" />新建分析项目
              </AppButton>

              <button
                v-if="activeProject"
                type="button"
                class="inline-flex items-center gap-1 px-2 py-2 text-sm font-medium text-neutral-600 dark:text-neutral-300 hover:text-brand-600 dark:hover:text-brand-400 transition-colors"
                @click="goToActiveStep('')"
              >
                <span>查看项目概览</span>
                <ArrowUpRightIcon class="w-4 h-4" />
              </button>
            </div>
          </div>

          <!-- 右 5 列：Cloudflare 高对比深碳黑实时遥测状态面板 -->
          <div class="lg:col-span-5">
            <div class="rounded-lg bg-[#111113] text-white border border-neutral-800 overflow-hidden shadow-pop">
              <!-- 标志性 2px 暖橙顶线 -->
              <div class="h-[2.5px] w-full bg-brand-gradient" />

              <!-- 面板头部 -->
              <div class="px-5 py-3.5 border-b border-neutral-800 flex items-center justify-between gap-3">
                <div class="flex items-center gap-2 min-w-0">
                  <span class="w-2 h-2 rounded-full bg-emerald-400 flex-shrink-0" />
                  <span class="text-[11px] font-mono uppercase tracking-[0.14em] text-neutral-400 truncate">
                    LIVE WORKSPACE TELEMETRY
                  </span>
                </div>
                <span class="text-[11px] font-mono text-brand-400 flex-shrink-0">
                  {{ sourceStats ? `${sourceStats.enabledSourceCount} SOURCES ONLINE` : 'READY' }}
                </span>
              </div>

              <!-- 当前项目快照 -->
              <div class="px-5 py-4 space-y-3">
                <template v-if="activeProject">
                  <div class="flex items-start justify-between gap-2">
                    <div class="min-w-0">
                      <p class="text-[11px] font-mono text-neutral-400">ACTIVE TARGET</p>
                      <p class="text-base font-semibold text-white truncate mt-0.5">
                        {{ activeProject.name }}
                      </p>
                    </div>
                    <span
                      :class="[
                        'px-2 py-0.5 rounded text-[11px] font-medium flex-shrink-0',
                        activeProject.status === 1
                          ? 'bg-emerald-500/20 text-emerald-300 ring-1 ring-inset ring-emerald-400/30'
                          : activeProject.status === 0
                            ? 'bg-neutral-800 text-neutral-300 ring-1 ring-inset ring-neutral-700'
                            : 'bg-amber-500/20 text-amber-300 ring-1 ring-inset ring-amber-400/30',
                      ]"
                    >
                      {{ statusBadge(activeProject.status).label }}
                    </span>
                  </div>

                  <div class="flex items-center gap-1.5 flex-wrap">
                    <span class="px-2 py-0.5 rounded bg-brand-500/20 text-brand-300 text-[11px] font-medium">
                      {{ activeProject.industry }}
                    </span>
                    <span
                      v-for="kw in (activeProject.keywords || []).slice(0, 4)"
                      :key="kw"
                      class="px-2 py-0.5 rounded bg-white/[0.06] text-neutral-300 text-[11px] font-mono"
                    >
                      #{{ kw }}
                    </span>
                    <span
                      v-if="(activeProject.keywords?.length || 0) > 4"
                      class="text-[11px] font-mono text-neutral-500"
                    >
                      +{{ activeProject.keywords.length - 4 }}
                    </span>
                  </div>
                </template>
                <p v-else class="text-xs text-neutral-400 py-2">
                  尚未创建分析项目，点击左侧按钮即可启动首个市场洞察任务。
                </p>
              </div>

              <!-- 3 栏无缝 1px 指标底条 -->
              <div class="grid grid-cols-3 divide-x divide-neutral-800 border-t border-neutral-800 bg-white/[0.02]">
                <div class="px-4 py-3.5">
                  <p class="text-[10px] font-mono uppercase tracking-wider text-neutral-400">活跃项目</p>
                  <p class="text-xl font-bold text-white tabular-nums mt-1">
                    {{ stats.active }}<span class="text-xs font-normal text-neutral-500"> / {{ stats.total }}</span>
                  </p>
                </div>
                <div class="px-4 py-3.5">
                  <p class="text-[10px] font-mono uppercase tracking-wider text-neutral-400">今日同步</p>
                  <p class="text-xl font-bold text-white tabular-nums mt-1">
                    {{ sourceStats ? sourceStats.today.syncs : '—' }}
                  </p>
                </div>
                <div class="px-4 py-3.5">
                  <p class="text-[10px] font-mono uppercase tracking-wider text-neutral-400">写入条数</p>
                  <p class="text-xl font-bold text-brand-400 tabular-nums mt-1">
                    {{ sourceStats ? sourceStats.today.records.toLocaleString() : '—' }}
                  </p>
                </div>
              </div>

              <!-- 底部快捷通道 -->
              <div class="px-5 py-2.5 border-t border-neutral-800 flex items-center justify-between text-xs">
                <button
                  v-if="userStore.isAdmin"
                  type="button"
                  class="inline-flex items-center gap-1.5 text-neutral-300 hover:text-brand-400 transition-colors"
                  @click="router.push('/settings/datasources')"
                >
                  <CircleStackIcon class="w-3.5 h-3.5" />
                  <span>管理多源爬虫与试抓</span>
                </button>
                <span v-else class="text-neutral-500">实时数据驱动分析</span>
                <button
                  type="button"
                  class="inline-flex items-center gap-1 text-brand-400 hover:text-brand-300 font-medium transition-colors"
                  @click="router.push('/reports')"
                >
                  <span>洞察报告</span>
                  <ArrowUpRightIcon class="w-3.5 h-3.5" />
                </button>
              </div>
            </div>
          </div>
        </div>
      </div>
    </section>

    <!-- ====== 主体内容区 ====== -->
    <div class="max-w-[1360px] mx-auto px-4 sm:px-6 lg:px-8 py-9 space-y-10">
      <!-- 加载态 -->
      <div v-if="projectStore.loading && !projectStore.projectList.length" class="space-y-6">
        <div class="rounded-lg border border-[color:var(--color-border)] bg-[color:var(--color-surface)] p-6">
          <AppSkeleton height="20px" width="30%" />
          <AppSkeleton class="mt-4" height="80px" />
        </div>
      </div>

      <!-- 空态 -->
      <div
        v-else-if="!projectStore.hasProjects"
        class="rounded-lg border border-[color:var(--color-border)] bg-[color:var(--color-surface)] p-10 text-center"
      >
        <AppEmpty
          :icon="FolderOpenIcon"
          size="lg"
          title="创建你的第一个市场分析项目"
          description="输入行业、目标市场与核心关键词，系统将自动并发采集多平台趋势并支持 AI 深度洞察。"
        >
          <template #action>
            <AppButton v-if="canEditContent" variant="primary" size="lg" @click="goCreateProject">
              <PlusIcon class="w-4 h-4" />开始第一个项目
            </AppButton>
          </template>
        </AppEmpty>
      </div>

      <template v-else>
        <!-- ====== BAND 2: 无缝 1px 瑞士网格 4 栏工作流条（彻底告别方框套方框） ====== -->
        <section>
          <div class="flex flex-wrap items-end justify-between gap-4 mb-4">
            <div>
              <p class="text-[11px] font-mono font-semibold uppercase tracking-[0.14em] text-brand-600 dark:text-brand-400">
                01 — 04 / ANALYSIS PIPELINE
              </p>
              <h2 class="text-xl font-bold tracking-tight text-neutral-900 dark:text-white mt-1">
                按步骤推进市场分析
              </h2>
            </div>

            <div class="flex items-center gap-2.5 flex-wrap">
              <select
                v-if="activeProject && projectStore.projectList.length > 1"
                :value="activeProject.id"
                class="h-8 px-2.5 rounded-md border border-[color:var(--color-border-strong)] bg-[color:var(--color-surface)] text-xs font-medium text-neutral-800 dark:text-neutral-200 focus:outline-none focus:border-brand-500"
                aria-label="切换当前分析项目"
                @change="handleSelectProject"
              >
                <option v-for="p in projectStore.projectList" :key="p.id" :value="p.id">
                  当前项目：{{ p.name }}
                </option>
              </select>

              <AppButton
                v-if="activeProject && canEditContent && activeProject.status !== 1"
                variant="secondary"
                size="sm"
                :loading="activatingId === activeProject.id"
                @click="handleActivateProject(activeProject)"
              >
                <CheckCircleIcon class="w-4 h-4 text-emerald-600 dark:text-emerald-400" />设为活跃项目
              </AppButton>
            </div>
          </div>

          <div class="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 divide-y sm:divide-y-0 lg:divide-x divide-[color:var(--color-border)] border border-[color:var(--color-border)] rounded-lg bg-[color:var(--color-surface)] overflow-hidden">
            <button
              v-for="item in workflowSteps"
              :key="item.suffix"
              type="button"
              class="group relative text-left p-6 hover:bg-brand-50/45 dark:hover:bg-brand-500/[0.06] transition-colors flex flex-col justify-between"
              @click="goToActiveStep(item.suffix)"
            >
              <div>
                <div class="flex items-center justify-between mb-5">
                  <span class="text-xs font-mono font-bold text-brand-600 dark:text-brand-400 tracking-wider">
                    {{ item.step }} / {{ item.tag }}
                  </span>
                  <component
                    :is="item.icon"
                    class="w-5 h-5 text-neutral-400 group-hover:text-brand-500 transition-colors"
                  />
                </div>
                <h3 class="text-[16px] font-bold text-neutral-900 dark:text-white group-hover:text-brand-600 dark:group-hover:text-brand-400 transition-colors">
                  {{ item.label }}
                </h3>
                <p class="text-xs text-neutral-500 dark:text-neutral-400 mt-2 leading-relaxed">
                  {{ item.desc }}
                </p>
              </div>

              <div class="mt-6 pt-3.5 border-t border-[color:var(--color-border)] flex items-center justify-between text-xs font-semibold text-neutral-700 dark:text-neutral-300 group-hover:text-brand-600 dark:group-hover:text-brand-400 transition-colors">
                <span>进入模块</span>
                <ArrowRightIcon class="w-3.5 h-3.5 group-hover:translate-x-1 transition-transform" />
              </div>
            </button>
          </div>
        </section>

        <!-- ====== BAND 3: 全宽编辑感项目索引列表（即使 1 个项目也饱满平衡） ====== -->
        <section>
          <div class="flex items-end justify-between gap-4 mb-4">
            <div>
              <p class="text-[11px] font-mono font-semibold uppercase tracking-[0.14em] text-neutral-400">
                PROJECTS INDEX
              </p>
              <h2 class="text-xl font-bold tracking-tight text-neutral-900 dark:text-white mt-1">
                最近项目
                <span class="text-sm font-mono font-normal text-neutral-400 ml-1">({{ stats.total }})</span>
              </h2>
            </div>
            <button
              type="button"
              class="inline-flex items-center gap-1 text-xs font-semibold text-brand-600 dark:text-brand-400 hover:text-brand-700 dark:hover:text-brand-300 transition-colors"
              @click="router.push('/projects')"
            >
              <span>管理全部项目</span>
              <ArrowRightIcon class="w-3.5 h-3.5" />
            </button>
          </div>

          <div class="border border-[color:var(--color-border)] rounded-lg bg-[color:var(--color-surface)] overflow-hidden divide-y divide-[color:var(--color-border)]">
            <!-- 表头栏（桌面端展示，增强秩序感） -->
            <div class="hidden md:grid md:grid-cols-12 gap-4 px-5 py-2.5 bg-[color:var(--color-surface-muted)]/60 text-[11px] font-mono uppercase tracking-wider text-neutral-500">
              <div class="col-span-4">项目与描述</div>
              <div class="col-span-2">行业 / 市场</div>
              <div class="col-span-2">监控规模</div>
              <div class="col-span-1">状态</div>
              <div class="col-span-3 text-right">快捷操作</div>
            </div>

            <!-- 项目行 -->
            <div
              v-for="project in recentProjects"
              :key="project.id"
              class="group grid grid-cols-1 md:grid-cols-12 gap-3 md:gap-4 items-center px-5 py-4 hover:bg-[color:var(--color-canvas)] transition-colors cursor-pointer"
              @click="goToProject(project)"
            >
              <div class="md:col-span-4 min-w-0">
                <div class="flex items-center gap-2">
                  <span class="w-1.5 h-5 rounded-full bg-brand-500/0 group-hover:bg-brand-500 transition-colors flex-shrink-0 -ml-2" />
                  <h3 class="text-[15px] font-semibold text-neutral-900 dark:text-white truncate group-hover:text-brand-600 dark:group-hover:text-brand-400 transition-colors">
                    {{ project.name }}
                  </h3>
                </div>
                <p v-if="project.description" class="text-xs text-neutral-500 dark:text-neutral-400 truncate mt-0.5 pl-1.5">
                  {{ project.description }}
                </p>
              </div>

              <div class="md:col-span-2 flex items-center gap-1.5 flex-wrap">
                <AppBadge tone="brand" outline>{{ project.industry }}</AppBadge>
                <span class="text-xs text-neutral-500 dark:text-neutral-400">{{ project.targetMarket }}</span>
              </div>

              <div class="md:col-span-2 text-xs text-neutral-600 dark:text-neutral-400 tabular-nums">
                {{ project.keywords?.length || 0 }} 关键词 · {{ project.competitors?.length || 0 }} 竞品
              </div>

              <div class="md:col-span-1">
                <AppBadge :tone="statusBadge(project.status).tone" dot>
                  {{ statusBadge(project.status).label }}
                </AppBadge>
              </div>

              <div class="md:col-span-3 flex items-center md:justify-end gap-1.5 flex-wrap">
                <button
                  v-if="canEditContent && project.status !== 1"
                  type="button"
                  class="px-2.5 py-1 rounded text-xs font-medium text-emerald-700 dark:text-emerald-300 bg-emerald-50 dark:bg-emerald-500/15 hover:bg-emerald-100 dark:hover:bg-emerald-500/25 transition-colors"
                  :disabled="activatingId === project.id"
                  @click.stop="handleActivateProject(project)"
                >
                  设为活跃
                </button>
                <button
                  v-if="FEATURES.trendDashboard"
                  type="button"
                  class="px-2.5 py-1 rounded text-xs font-medium text-brand-700 dark:text-brand-400 bg-brand-50 dark:bg-brand-500/15 hover:bg-brand-100 dark:hover:bg-brand-500/25 transition-colors"
                  @click.stop="goToProject(project, '/dashboard')"
                >
                  趋势
                </button>
                <button
                  type="button"
                  class="px-2.5 py-1 rounded text-xs font-medium text-neutral-700 dark:text-neutral-300 bg-[color:var(--color-surface-muted)] hover:bg-neutral-200 dark:hover:bg-neutral-700 transition-colors"
                  @click.stop="goToProject(project, '/insights')"
                >
                  洞察
                </button>
                <button
                  type="button"
                  class="px-2 py-1 rounded text-xs font-medium text-neutral-500 hover:text-neutral-900 dark:hover:text-white transition-colors"
                  @click.stop="goToProject(project)"
                >
                  概览 →
                </button>
              </div>
            </div>
          </div>
        </section>

        <!-- ====== BAND 4: 协作与报告双栏收尾带 ====== -->
        <section class="grid grid-cols-1 md:grid-cols-2 gap-4">
          <button
            type="button"
            class="group text-left rounded-lg border border-[color:var(--color-border)] bg-[color:var(--color-surface)] hover:border-brand-500 p-6 transition-colors flex items-center justify-between gap-4"
            @click="goToActiveStep('/board')"
          >
            <div class="flex items-start gap-4 min-w-0">
              <div class="w-10 h-10 rounded-md bg-[color:var(--color-surface-muted)] flex items-center justify-center text-neutral-800 dark:text-neutral-200 flex-shrink-0">
                <ViewColumnsIcon class="w-5 h-5" />
              </div>
              <div class="min-w-0">
                <p class="text-[11px] font-mono uppercase tracking-wider text-neutral-400">COLLABORATION</p>
                <h3 class="text-base font-bold text-neutral-900 dark:text-white mt-0.5 group-hover:text-brand-600 dark:group-hover:text-brand-400 transition-colors">
                  项目协作看板
                </h3>
                <p class="text-xs text-neutral-500 dark:text-neutral-400 mt-1">
                  将 AI 洞察结论拆解为团队行动任务，拖拽推进执行状态。
                </p>
              </div>
            </div>
            <ArrowRightIcon class="w-4 h-4 text-neutral-400 group-hover:text-brand-500 group-hover:translate-x-1 transition-all flex-shrink-0" />
          </button>

          <button
            type="button"
            class="group text-left rounded-lg border border-brand-200/80 dark:border-brand-500/30 bg-brand-50/45 dark:bg-brand-500/[0.08] hover:border-brand-500 p-6 transition-colors flex items-center justify-between gap-4"
            @click="router.push('/reports')"
          >
            <div class="flex items-start gap-4 min-w-0">
              <div class="w-10 h-10 rounded-md bg-brand-500 flex items-center justify-center text-white flex-shrink-0">
                <DocumentTextIcon class="w-5 h-5" />
              </div>
              <div class="min-w-0">
                <p class="text-[11px] font-mono uppercase tracking-wider text-brand-700 dark:text-brand-400">DELIVERY</p>
                <h3 class="text-base font-bold text-neutral-900 dark:text-white mt-0.5">
                  洞察报告交付中心
                </h3>
                <p class="text-xs text-neutral-600 dark:text-neutral-300 mt-1">
                  汇编多源趋势图表与深度分析，一键生成可对外分享的研究报告。
                </p>
              </div>
            </div>
            <ArrowRightIcon class="w-4 h-4 text-brand-600 dark:text-brand-400 group-hover:translate-x-1 transition-all flex-shrink-0" />
          </button>
        </section>
      </template>
    </div>
  </div>
</template>
