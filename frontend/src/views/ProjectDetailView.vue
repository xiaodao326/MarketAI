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
  TagIcon,
  CalendarDaysIcon,
  CheckCircleIcon,
} from '@heroicons/vue/24/outline'
import { useDataSources } from '@/composables/useDataSources'
import ProjectEditModal from './projects/ProjectEditModal.vue'
import type { Project } from '@/types/project'
import AppCard from '@/components/ui/AppCard.vue'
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
    label: 'AI 需求洞察',
    tag: '痛点与机会',
    desc: '基于行业背景与趋势数据，生成结构化痛点、市场机会、风险与行动建议。',
    icon: LightBulbIcon,
    route: `/projects/${id.value}/insights`,
    accent: 'text-amber-600 dark:text-amber-400 bg-amber-50 dark:bg-amber-500/10',
  },
  {
    key: 'persona',
    label: '用户画像',
    tag: '目标客群',
    desc: '自动提炼 3–5 个典型用户画像，涵盖购买动机、预算范围与代表性引言。',
    icon: UserGroupIcon,
    route: `/projects/${id.value}/personas`,
    accent: 'text-brand-600 dark:text-brand-400 bg-brand-50 dark:bg-brand-500/10',
  },
  {
    key: 'competitor',
    label: '竞品分析',
    tag: '竞争格局',
    desc: '针对项目配置的竞品生成功能对比矩阵与差异化切入建议。',
    icon: BuildingOffice2Icon,
    route: `/projects/${id.value}/competitors`,
    accent: 'text-emerald-600 dark:text-emerald-400 bg-emerald-50 dark:bg-emerald-500/10',
  },
])

const deliveryModules = computed(() => [
  {
    key: 'board',
    label: '项目协作看板',
    desc: '以看板拆分研究任务、指派成员并同步跟进分析进度。',
    icon: ViewColumnsIcon,
    route: `/projects/${id.value}/board`,
    accent: 'text-rose-600 dark:text-rose-400 bg-rose-50 dark:bg-rose-500/10',
  },
  {
    key: 'reports',
    label: '洞察报告输出',
    desc: '将趋势图表与 AI 分析结论汇编为可分享的正式研究报告。',
    icon: DocumentTextIcon,
    route: '/reports',
    accent: 'text-brand-600 dark:text-brand-400 bg-brand-50 dark:bg-brand-500/10',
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
  <div class="max-w-[1400px] mx-auto space-y-6">
    <!-- 加载态 -->
    <div v-if="loading" class="space-y-4">
      <AppCard padding="lg">
        <AppSkeleton height="24px" width="40%" />
        <AppSkeleton class="mt-4" height="14px" width="75%" />
      </AppCard>
      <div class="grid grid-cols-1 md:grid-cols-3 gap-4">
        <AppCard v-for="i in 3" :key="i" padding="lg">
          <AppSkeleton height="18px" width="50%" />
          <AppSkeleton class="mt-3" :rows="2" height="12px" />
        </AppCard>
      </div>
    </div>

    <template v-else-if="project">
      <!-- 项目概览头部信息卡 -->
      <AppCard padding="lg" class="relative overflow-hidden">
        <div class="absolute inset-x-0 top-0 h-[3px] bg-brand-gradient" />
        <div class="absolute -top-24 -right-24 w-72 h-72 rounded-full bg-brand-500/10 dark:bg-brand-500/15 blur-3xl pointer-events-none" />

        <div class="relative flex items-start justify-between gap-4 flex-wrap">
          <div class="min-w-0 flex-1">
            <div class="flex items-center gap-2.5 flex-wrap mb-2">
              <h1 class="text-[24px] font-bold text-neutral-900 dark:text-white tracking-tight leading-tight">
                {{ project.name }}
              </h1>
              <AppBadge :tone="statusBadge(project.status).tone" dot>
                {{ statusBadge(project.status).label }}
              </AppBadge>
            </div>
            <p
              v-if="project.description"
              class="text-sm text-neutral-600 dark:text-neutral-400 mb-3 leading-relaxed max-w-3xl"
            >
              {{ project.description }}
            </p>
            <div class="flex items-center gap-3 flex-wrap text-xs text-neutral-500 dark:text-neutral-400">
              <AppBadge tone="brand" outline>
                <BuildingOffice2Icon class="w-3 h-3" />{{ project.industry }}
              </AppBadge>
              <span>目标市场：{{ project.targetMarket }}</span>
              <span class="inline-flex items-center gap-1">
                <TagIcon class="w-3 h-3" />{{ project.keywords?.length || 0 }} 个关键词
              </span>
              <span class="inline-flex items-center gap-1">
                <CalendarDaysIcon class="w-3 h-3" />创建于 {{ new Date(project.createdAt).toLocaleDateString('zh-CN') }}
              </span>
            </div>
          </div>

          <div
            v-if="canEditContent || canManageTeam"
            class="flex items-center gap-2 flex-shrink-0 flex-wrap"
          >
            <AppButton
              v-if="canEditContent && project.status !== 1"
              variant="gradient"
              size="sm"
              :loading="updatingStatus"
              @click="handleSwitchStatus(1)"
            >
              <CheckCircleIcon class="w-4 h-4" />{{ project.status === 2 ? '恢复为活跃' : '设为活跃项目' }}
            </AppButton>
            <AppButton
              v-if="canEditContent"
              :variant="project.status === 1 ? 'gradient' : 'secondary'"
              size="sm"
              :loading="collecting"
              @click="handleCollectNow"
            >
              <CloudArrowDownIcon class="w-4 h-4" />立即采集
            </AppButton>
            <AppButton v-if="canEditContent" variant="secondary" size="sm" @click="showEditModal = true">
              <PencilIcon class="w-3.5 h-3.5" />编辑
            </AppButton>
            <AppButton v-if="canManageTeam && project.status !== 2" variant="ghost" size="sm" @click="handleArchive">
              <TrashIcon class="w-3.5 h-3.5" />归档
            </AppButton>
          </div>
        </div>

        <!-- 监控关键词 & 竞品标签 -->
        <div
          v-if="project.keywords?.length || project.competitors?.length"
          class="mt-5 pt-4 border-t border-[color:var(--color-border)] flex flex-wrap gap-x-8 gap-y-3"
        >
          <div v-if="project.keywords?.length" class="min-w-0">
            <p class="text-[11px] font-medium text-neutral-400 mb-1.5">监控关键词</p>
            <div class="flex flex-wrap gap-1.5">
              <span
                v-for="kw in project.keywords"
                :key="kw"
                class="px-2.5 py-0.5 bg-brand-50 dark:bg-brand-500/10 text-brand-700 dark:text-brand-300 text-xs rounded-full"
              >
                {{ kw }}
              </span>
            </div>
          </div>
          <div v-if="project.competitors?.length" class="min-w-0">
            <p class="text-[11px] font-medium text-neutral-400 mb-1.5">追踪竞品</p>
            <div class="flex flex-wrap gap-1.5">
              <span
                v-for="comp in project.competitors"
                :key="comp"
                class="px-2.5 py-0.5 bg-[color:var(--color-surface-muted)] text-neutral-700 dark:text-neutral-300 text-xs rounded-full"
              >
                {{ comp }}
              </span>
            </div>
          </div>
        </div>
      </AppCard>

      <!-- 阶段 01：市场数据采集与趋势监测 -->
      <section v-if="FEATURES.trendDashboard" class="space-y-3">
        <div class="flex items-center gap-2">
          <span class="inline-flex items-center justify-center px-2 py-0.5 rounded bg-brand-50 dark:bg-brand-500/15 text-brand-700 dark:text-brand-300 text-[11px] font-mono font-semibold">
            01
          </span>
          <h2 class="text-sm font-semibold text-neutral-900 dark:text-neutral-100">
            数据采集与市场趋势
          </h2>
          <span class="text-xs text-neutral-400">先采集多平台真实热度，为后续 AI 分析提供依据</span>
        </div>

        <AppCard padding="md" hoverable class="group" @click="router.push(`/projects/${id}/dashboard`)">
          <div class="flex flex-col sm:flex-row sm:items-center justify-between gap-4">
            <div class="flex items-start gap-4 min-w-0">
              <div class="w-11 h-11 rounded-xl bg-brand-50 dark:bg-brand-500/15 text-brand-600 dark:text-brand-400 flex items-center justify-center flex-shrink-0">
                <ChartBarIcon class="w-6 h-6" />
              </div>
              <div class="min-w-0">
                <h3 class="text-[15px] font-semibold text-neutral-900 dark:text-neutral-100 group-hover:text-brand-600 dark:group-hover:text-brand-400 transition-colors">
                  趋势仪表盘
                </h3>
                <p class="text-sm text-neutral-500 dark:text-neutral-400 mt-0.5">
                  汇总百度搜索热度、微博/知乎/Reddit 社媒讨论、关键词排行与异常波动告警。
                </p>
              </div>
            </div>
            <div class="flex items-center gap-2 flex-shrink-0">
              <AppButton
                v-if="canEditContent"
                variant="secondary"
                size="sm"
                :loading="collecting"
                @click.stop="handleCollectNow"
              >
                <CloudArrowDownIcon class="w-4 h-4" />触发采集
              </AppButton>
              <AppButton variant="primary" size="sm" @click.stop="router.push(`/projects/${id}/dashboard`)">
                查看趋势<ArrowRightIcon class="w-3.5 h-3.5" />
              </AppButton>
            </div>
          </div>
        </AppCard>
      </section>

      <!-- 阶段 02：AI 深度市场分析 -->
      <section class="space-y-3">
        <div class="flex items-center gap-2">
          <span class="inline-flex items-center justify-center px-2 py-0.5 rounded bg-brand-50 dark:bg-brand-500/15 text-brand-700 dark:text-brand-300 text-[11px] font-mono font-semibold">
            02
          </span>
          <h2 class="text-sm font-semibold text-neutral-900 dark:text-neutral-100">
            AI 深度市场分析
          </h2>
          <span class="text-xs text-neutral-400">从需求、客群与竞品三个维度拆解市场机会</span>
        </div>

        <div class="grid grid-cols-1 md:grid-cols-3 gap-4">
          <button
            v-for="m in aiModules"
            :key="m.key"
            type="button"
            class="group text-left rounded-xl bg-[color:var(--color-surface)] border border-[color:var(--color-border)] p-5 hover:-translate-y-0.5 hover:border-brand-300 hover:shadow-card-hover transition-all flex flex-col"
            @click="router.push(m.route)"
          >
            <div class="flex items-center justify-between mb-3.5">
              <div :class="['w-10 h-10 rounded-xl flex items-center justify-center', m.accent]">
                <component :is="m.icon" class="w-5 h-5" />
              </div>
              <span class="text-[11px] px-2 py-0.5 rounded-full bg-[color:var(--color-surface-muted)] text-neutral-500 dark:text-neutral-400">
                {{ m.tag }}
              </span>
            </div>
            <h3 class="text-[15px] font-semibold text-neutral-900 dark:text-neutral-100 group-hover:text-brand-600 dark:group-hover:text-brand-400 transition-colors">
              {{ m.label }}
            </h3>
            <p class="text-xs text-neutral-500 dark:text-neutral-400 mt-1.5 leading-relaxed flex-1">
              {{ m.desc }}
            </p>
            <div class="mt-4 pt-3 border-t border-[color:var(--color-border)] flex items-center justify-between text-xs font-medium text-brand-600 dark:text-brand-400">
              <span>进入分析</span>
              <ArrowRightIcon class="w-3.5 h-3.5 group-hover:translate-x-0.5 transition-transform" />
            </div>
          </button>
        </div>
      </section>

      <!-- 阶段 03：团队协作与报告交付 -->
      <section class="space-y-3">
        <div class="flex items-center gap-2">
          <span class="inline-flex items-center justify-center px-2 py-0.5 rounded bg-brand-50 dark:bg-brand-500/15 text-brand-700 dark:text-brand-300 text-[11px] font-mono font-semibold">
            03
          </span>
          <h2 class="text-sm font-semibold text-neutral-900 dark:text-neutral-100">
            协作推进与报告沉淀
          </h2>
          <span class="text-xs text-neutral-400">将分析结论转化为行动任务与可分享报告</span>
        </div>

        <div class="grid grid-cols-1 sm:grid-cols-2 gap-4">
          <button
            v-for="m in deliveryModules"
            :key="m.key"
            type="button"
            class="group text-left rounded-xl bg-[color:var(--color-surface)] border border-[color:var(--color-border)] p-4 hover:border-brand-300 hover:shadow-card transition-all flex items-center gap-4"
            @click="router.push(m.route)"
          >
            <div :class="['w-10 h-10 rounded-xl flex items-center justify-center flex-shrink-0', m.accent]">
              <component :is="m.icon" class="w-5 h-5" />
            </div>
            <div class="min-w-0 flex-1">
              <h3 class="text-sm font-semibold text-neutral-900 dark:text-neutral-100 group-hover:text-brand-600 dark:group-hover:text-brand-400 transition-colors">
                {{ m.label }}
              </h3>
              <p class="text-xs text-neutral-500 dark:text-neutral-400 mt-0.5 leading-relaxed">
                {{ m.desc }}
              </p>
            </div>
            <ArrowRightIcon class="w-4 h-4 text-neutral-300 dark:text-neutral-600 group-hover:text-brand-500 group-hover:translate-x-0.5 transition-all flex-shrink-0" />
          </button>
        </div>
      </section>

      <ProjectEditModal
        v-if="showEditModal && project && canEditContent"
        :project="project"
        @close="showEditModal = false"
        @updated="handleUpdated"
      />
    </template>
  </div>
</template>
