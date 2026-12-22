<script setup lang="ts">
import { ref, onMounted, computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useProjectStore } from '@/stores/project'
import {
  PencilIcon,
  TrashIcon,
  CloudArrowDownIcon,
  ChartBarIcon,
  LightBulbIcon,
  UserGroupIcon,
  BuildingOffice2Icon,
  ViewColumnsIcon,
  DocumentTextIcon,
  ArrowRightIcon,
  CalendarDaysIcon,
  CheckCircleIcon,
} from '@heroicons/vue/24/outline'
import { useDataSources } from '@/composables/useDataSources'
import ProjectEditModal from './projects/ProjectEditModal.vue'
import type { Project } from '@/types/project'
import AppButton from '@/components/ui/AppButton.vue'
import AppBadge from '@/components/ui/AppBadge.vue'
import AppSkeleton from '@/components/ui/AppSkeleton.vue'
import { usePermission } from '@/composables/usePermission'
import { FEATURES } from '@/config/features'
import { confirm, toast } from '@/utils/feedback'

const route = useRoute()
const router = useRouter()
const projectStore = useProjectStore()
const { canEditContent, canManageTeam } = usePermission()

const project = ref<Project | null>(null)
const loading = ref(true)
const collecting = ref(false)
const updatingStatus = ref(false)
const showEditModal = ref(false)
const { collectProjectAll } = useDataSources()

const id = computed(() => Number(route.params.id))

const aiModules = computed(() => [
  {
    key: 'insight',
    step: '02',
    tag: 'INSIGHTS',
    label: 'AI 需求洞察',
    desc: '基于行业背景与趋势数据，生成结构化痛点、市场机会、风险与行动建议。',
    icon: LightBulbIcon,
    route: `/projects/${id.value}/insights`,
  },
  {
    key: 'persona',
    step: '03',
    tag: 'PERSONAS',
    label: '目标用户画像',
    desc: '自动提炼 3–5 个典型用户画像，涵盖购买动机、预算范围与代表性引言。',
    icon: UserGroupIcon,
    route: `/projects/${id.value}/personas`,
  },
  {
    key: 'competitor',
    step: '04',
    tag: 'COMPETITORS',
    label: '竞品格局分析',
    desc: '针对项目配置的竞品生成功能对比矩阵与差异化切入建议。',
    icon: BuildingOffice2Icon,
    route: `/projects/${id.value}/competitors`,
  },
])

const statusBadge = (status: number): { label: string; tone: 'neutral' | 'success' | 'warning' } => {
  switch (status) {
    case 0: return { label: '草稿', tone: 'neutral' }
    case 1: return { label: '活跃', tone: 'success' }
    case 2: return { label: '归档', tone: 'warning' }
    default: return { label: '未知', tone: 'neutral' }
  }
}

async function loadProject() {
  loading.value = true
  try {
    project.value = await projectStore.fetchDetail(id.value)
  } catch {
    router.replace('/projects')
  } finally {
    loading.value = false
  }
}

async function handleArchive() {
  if (!project.value) return
  const ok = await confirm(
    `项目「${project.value.name}」归档后不再展示在活跃列表，可随时通过筛选查看。`,
    '归档项目',
    { type: 'warning', confirmText: '归档', danger: true },
  )
  if (!ok) return
  try {
    await projectStore.remove(project.value.id)
    toast.success('项目已归档')
    router.push('/projects')
  } catch (e) {
    toast.error((e as Error).message || '归档失败')
  }
}

function handleUpdated(updated: Project) {
  project.value = updated
  showEditModal.value = false
}

async function handleCollectNow() {
  if (!project.value || collecting.value) return
  collecting.value = true
  try {
    await collectProjectAll(project.value.id)
    toast.success('已启动多源爬虫采集，数据将在后台写入趋势仪表盘')
  } catch (e) {
    toast.error((e as Error).message || '触发采集失败')
  } finally {
    collecting.value = false
  }
}

async function handleSwitchStatus(nextStatus: number) {
  if (!project.value || updatingStatus.value) return
  updatingStatus.value = true
  try {
    project.value = await projectStore.update(project.value.id, { status: nextStatus })
    toast.success(nextStatus === 1 ? '项目已设为活跃' : '项目已转为草稿')
  } catch (e) {
    toast.error((e as Error).message || '更新项目状态失败')
  } finally {
    updatingStatus.value = false
  }
}

onMounted(() => loadProject())
</script>

<template>
  <div class="w-full">
    <!-- 加载态 -->
    <div v-if="loading" class="max-w-[1360px] mx-auto px-4 sm:px-6 lg:px-8 py-8 space-y-6">
      <div class="rounded-lg border border-[color:var(--color-border)] bg-[color:var(--color-surface)] p-6">
        <AppSkeleton height="28px" width="40%" />
        <AppSkeleton class="mt-4" height="14px" width="75%" />
      </div>
    </div>

    <template v-else-if="project">
      <!-- ====== 通栏项目 Hero 信息带 ====== -->
      <section class="bg-[color:var(--color-surface)] bg-cf-dots border-b border-[color:var(--color-border)]">
        <div class="max-w-[1360px] mx-auto px-4 sm:px-6 lg:px-8 py-8">
          <div class="flex items-start justify-between gap-6 flex-wrap">
            <div class="min-w-0 flex-1 space-y-2.5">
              <div class="flex items-center gap-2 flex-wrap">
                <span class="text-[11px] font-mono font-semibold uppercase tracking-[0.14em] text-brand-600 dark:text-brand-400">
                  PROJECT OVERVIEW
                </span>
                <AppBadge :tone="statusBadge(project.status).tone" dot>
                  {{ statusBadge(project.status).label }}
                </AppBadge>
                <AppBadge tone="brand" outline>{{ project.industry }}</AppBadge>
                <span class="text-xs text-neutral-500">· {{ project.targetMarket }}</span>
                <span class="text-xs text-neutral-400 inline-flex items-center gap-1">
                  · <CalendarDaysIcon class="w-3.5 h-3.5" /> {{ new Date(project.createdAt).toLocaleDateString('zh-CN') }}
                </span>
              </div>

              <h1 class="text-2xl sm:text-[32px] font-bold tracking-[-0.025em] text-neutral-900 dark:text-white leading-tight">
                {{ project.name }}
              </h1>

              <p
                v-if="project.description"
                class="text-sm text-neutral-600 dark:text-neutral-400 leading-relaxed max-w-3xl"
              >
                {{ project.description }}
              </p>
            </div>

            <div
              v-if="canEditContent || canManageTeam"
              class="flex items-center gap-2 flex-shrink-0 flex-wrap"
            >
              <AppButton
                v-if="canEditContent && project.status !== 1"
                variant="primary"
                size="md"
                :loading="updatingStatus"
                @click="handleSwitchStatus(1)"
              >
                <CheckCircleIcon class="w-4 h-4" />{{ project.status === 2 ? '恢复为活跃' : '设为活跃项目' }}
              </AppButton>
              <AppButton
                v-if="canEditContent"
                :variant="project.status === 1 ? 'primary' : 'secondary'"
                size="md"
                :loading="collecting"
                @click="handleCollectNow"
              >
                <CloudArrowDownIcon class="w-4 h-4" />立即采集
              </AppButton>
              <AppButton v-if="canEditContent" variant="secondary" size="md" @click="showEditModal = true">
                <PencilIcon class="w-3.5 h-3.5" />编辑
              </AppButton>
              <AppButton v-if="canManageTeam && project.status !== 2" variant="ghost" size="md" @click="handleArchive">
                <TrashIcon class="w-3.5 h-3.5" />归档
              </AppButton>
            </div>
          </div>

          <!-- 关键词与竞品水平元信息条 -->
          <div
            v-if="project.keywords?.length || project.competitors?.length"
            class="mt-6 pt-5 border-t border-[color:var(--color-border)] flex flex-wrap gap-x-10 gap-y-3"
          >
            <div v-if="project.keywords?.length">
              <p class="text-[10px] font-mono uppercase tracking-wider text-neutral-400 mb-1.5">
                MONITORED KEYWORDS ({{ project.keywords.length }})
              </p>
              <div class="flex flex-wrap gap-1.5">
                <span
                  v-for="kw in project.keywords"
                  :key="kw"
                  class="px-2 py-0.5 rounded bg-brand-50 dark:bg-brand-500/15 text-brand-700 dark:text-brand-300 text-xs font-mono"
                >
                  #{{ kw }}
                </span>
              </div>
            </div>
            <div v-if="project.competitors?.length">
              <p class="text-[10px] font-mono uppercase tracking-wider text-neutral-400 mb-1.5">
                TRACKED COMPETITORS ({{ project.competitors.length }})
              </p>
              <div class="flex flex-wrap gap-1.5">
                <span
                  v-for="comp in project.competitors"
                  :key="comp"
                  class="px-2 py-0.5 rounded bg-[color:var(--color-surface-muted)] text-neutral-700 dark:text-neutral-300 text-xs"
                >
                  {{ comp }}
                </span>
              </div>
            </div>
          </div>
        </div>
      </section>

      <!-- ====== 主分析阶段内容 ====== -->
      <div class="max-w-[1360px] mx-auto px-4 sm:px-6 lg:px-8 py-8 space-y-8">
        <!-- 阶段 01：高对比深碳黑趋势监测横幅 -->
        <section v-if="FEATURES.trendDashboard">
          <div class="rounded-lg bg-[#111113] text-white border border-neutral-800 overflow-hidden">
            <div class="h-[2.5px] bg-brand-gradient" />
            <div class="grid grid-cols-1 lg:grid-cols-12 divide-y lg:divide-y-0 lg:divide-x divide-neutral-800">
              <div class="lg:col-span-8 p-6 sm:p-7 flex flex-col justify-between gap-5">
                <div>
                  <div class="inline-flex items-center gap-2 text-[11px] font-mono uppercase tracking-[0.14em] text-brand-400">
                    <ChartBarIcon class="w-4 h-4" />
                    <span>STAGE 01 / LIVE MARKET TELEMETRY</span>
                  </div>
                  <h2 class="text-xl font-bold text-white mt-2">
                    多源趋势监测仪表盘
                  </h2>
                  <p class="text-sm text-neutral-400 mt-1.5 max-w-2xl leading-relaxed">
                    实时聚合百度搜索热度、微博/知乎/Reddit 社媒讨论、关键词排行与异常波动，为后续 AI 深度分析提供真实数据支撑。
                  </p>
                </div>
                <div class="flex items-center gap-3 flex-wrap">
                  <AppButton variant="primary" size="md" @click="router.push(`/projects/${id}/dashboard`)">
                    <span>打开趋势仪表盘</span>
                    <ArrowRightIcon class="w-4 h-4" />
                  </AppButton>
                  <button
                    v-if="canEditContent"
                    type="button"
                    class="inline-flex items-center gap-1.5 h-9 px-3.5 rounded-md border border-neutral-700 text-xs font-medium text-neutral-200 hover:border-brand-500 hover:text-white transition-colors disabled:opacity-50"
                    :disabled="collecting"
                    @click="handleCollectNow"
                  >
                    <CloudArrowDownIcon class="w-4 h-4" />
                    <span>{{ collecting ? '采集中…' : '立即并发采集' }}</span>
                  </button>
                </div>
              </div>

              <!-- 右侧 3 格元信息统计 -->
              <div class="lg:col-span-4 grid grid-cols-3 lg:grid-cols-1 divide-x lg:divide-x-0 lg:divide-y divide-neutral-800 bg-white/[0.02]">
                <div class="p-4 sm:px-6 flex flex-col justify-center">
                  <span class="text-[10px] font-mono uppercase tracking-wider text-neutral-500">监控关键词</span>
                  <span class="text-2xl font-bold text-white tabular-nums mt-0.5">{{ project.keywords?.length || 0 }}</span>
                </div>
                <div class="p-4 sm:px-6 flex flex-col justify-center">
                  <span class="text-[10px] font-mono uppercase tracking-wider text-neutral-500">追踪竞品</span>
                  <span class="text-2xl font-bold text-white tabular-nums mt-0.5">{{ project.competitors?.length || 0 }}</span>
                </div>
                <div class="p-4 sm:px-6 flex flex-col justify-center">
                  <span class="text-[10px] font-mono uppercase tracking-wider text-neutral-500">项目状态</span>
                  <span class="text-sm font-semibold text-brand-400 mt-1">{{ statusBadge(project.status).label }}</span>
                </div>
              </div>
            </div>
          </div>
        </section>

        <!-- 阶段 02：AI 深度分析无缝 3 栏瑞士网格 -->
        <section>
          <div class="mb-3.5">
            <p class="text-[11px] font-mono font-semibold uppercase tracking-[0.14em] text-brand-600 dark:text-brand-400">
              STAGE 02 / AI ANALYSIS SUITE
            </p>
            <h2 class="text-lg font-bold text-neutral-900 dark:text-white mt-0.5">
              AI 深度市场分析
            </h2>
          </div>

          <div class="grid grid-cols-1 md:grid-cols-3 divide-y md:divide-y-0 md:divide-x divide-[color:var(--color-border)] border border-[color:var(--color-border)] rounded-lg bg-[color:var(--color-surface)] overflow-hidden">
            <button
              v-for="m in aiModules"
              :key="m.key"
              type="button"
              class="group text-left p-6 hover:bg-brand-50/45 dark:hover:bg-brand-500/[0.06] transition-colors flex flex-col justify-between"
              @click="router.push(m.route)"
            >
              <div>
                <div class="flex items-center justify-between mb-4">
                  <span class="text-xs font-mono font-bold text-brand-600 dark:text-brand-400">
                    {{ m.step }} / {{ m.tag }}
                  </span>
                  <component :is="m.icon" class="w-5 h-5 text-neutral-400 group-hover:text-brand-500 transition-colors" />
                </div>
                <h3 class="text-base font-bold text-neutral-900 dark:text-white group-hover:text-brand-600 dark:group-hover:text-brand-400 transition-colors">
                  {{ m.label }}
                </h3>
                <p class="text-xs text-neutral-500 dark:text-neutral-400 mt-2 leading-relaxed">
                  {{ m.desc }}
                </p>
              </div>
              <div class="mt-6 pt-3.5 border-t border-[color:var(--color-border)] flex items-center justify-between text-xs font-semibold text-neutral-700 dark:text-neutral-300 group-hover:text-brand-600 dark:group-hover:text-brand-400 transition-colors">
                <span>进入分析</span>
                <ArrowRightIcon class="w-3.5 h-3.5 group-hover:translate-x-1 transition-transform" />
              </div>
            </button>
          </div>
        </section>

        <!-- 阶段 03：团队协作与报告交付双栏条 -->
        <section class="grid grid-cols-1 md:grid-cols-2 gap-4">
          <button
            type="button"
            class="group text-left rounded-lg border border-[color:var(--color-border)] bg-[color:var(--color-surface)] hover:border-brand-500 p-5 transition-colors flex items-center justify-between gap-4"
            @click="router.push(`/projects/${id}/board`)"
          >
            <div class="flex items-start gap-3.5 min-w-0">
              <div class="w-10 h-10 rounded-md bg-[color:var(--color-surface-muted)] flex items-center justify-center text-neutral-800 dark:text-neutral-200 flex-shrink-0">
                <ViewColumnsIcon class="w-5 h-5" />
              </div>
              <div class="min-w-0">
                <p class="text-[10px] font-mono uppercase tracking-wider text-neutral-400">05 / BOARD</p>
                <h3 class="text-sm font-bold text-neutral-900 dark:text-white mt-0.5 group-hover:text-brand-600 dark:group-hover:text-brand-400 transition-colors">
                  项目协作看板
                </h3>
                <p class="text-xs text-neutral-500 dark:text-neutral-400 mt-0.5">
                  拆分研究任务、指派成员并同步推进状态。
                </p>
              </div>
            </div>
            <ArrowRightIcon class="w-4 h-4 text-neutral-400 group-hover:text-brand-500 group-hover:translate-x-1 transition-all flex-shrink-0" />
          </button>

          <button
            type="button"
            class="group text-left rounded-lg border border-brand-200/80 dark:border-brand-500/30 bg-brand-50/45 dark:bg-brand-500/[0.08] hover:border-brand-500 p-5 transition-colors flex items-center justify-between gap-4"
            @click="router.push('/reports')"
          >
            <div class="flex items-start gap-3.5 min-w-0">
              <div class="w-10 h-10 rounded-md bg-brand-500 flex items-center justify-center text-white flex-shrink-0">
                <DocumentTextIcon class="w-5 h-5" />
              </div>
              <div class="min-w-0">
                <p class="text-[10px] font-mono uppercase tracking-wider text-brand-700 dark:text-brand-400">DELIVERY / REPORTS</p>
                <h3 class="text-sm font-bold text-neutral-900 dark:text-white mt-0.5">
                  洞察报告输出
                </h3>
                <p class="text-xs text-neutral-600 dark:text-neutral-300 mt-0.5">
                  将趋势数据与 AI 分析汇编为可分享研究报告。
                </p>
              </div>
            </div>
            <ArrowRightIcon class="w-4 h-4 text-brand-600 dark:text-brand-400 group-hover:translate-x-1 transition-all flex-shrink-0" />
          </button>
        </section>
      </div>

      <ProjectEditModal
        v-if="showEditModal && project && canEditContent"
        :project="project"
        @close="showEditModal = false"
        @updated="handleUpdated"
      />
    </template>
  </div>
</template>
