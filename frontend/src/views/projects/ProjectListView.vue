<script setup lang="ts">
import { ref, onMounted, computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useProjectStore } from '@/stores/project'
import { FEATURES } from '@/config/features'
import {
  PlusIcon,
  MagnifyingGlassIcon,
  FolderOpenIcon,
  TrashIcon,
  CalendarDaysIcon,
  ArrowRightIcon,
  Squares2X2Icon,
  Bars3BottomLeftIcon,
  CheckCircleIcon,
} from '@heroicons/vue/24/outline'
import ProjectCreateModal from './ProjectCreateModal.vue'
import type { Project } from '@/types/project'
import AppButton from '@/components/ui/AppButton.vue'
import AppBadge from '@/components/ui/AppBadge.vue'
import AppEmpty from '@/components/ui/AppEmpty.vue'
import AppSkeleton from '@/components/ui/AppSkeleton.vue'
import { usePermission } from '@/composables/usePermission'
import { confirm, toast } from '@/utils/feedback'

const route = useRoute()
const router = useRouter()
const projectStore = useProjectStore()
const { canEditContent, canManageTeam } = usePermission()

const searchKeyword = ref('')
const statusFilter = ref<number | undefined>(undefined)
const viewMode = ref<'list' | 'grid'>('list')
const showCreateModal = ref(false)
const deletingId = ref<number | null>(null)
const activatingId = ref<number | null>(null)
const currentPage = ref(1)
const pageSize = 12

const statusOptions = [
  { value: undefined, label: '全部' },
  { value: 1, label: '活跃' },
  { value: 0, label: '草稿' },
  { value: 2, label: '归档' },
]

function statusBadge(status: number): { label: string; tone: 'neutral' | 'success' | 'warning'; bar: string } {
  switch (status) {
    case 0: return { label: '草稿', tone: 'neutral', bar: 'bg-neutral-300 dark:bg-neutral-700' }
    case 1: return { label: '活跃', tone: 'success', bar: 'bg-emerald-500' }
    case 2: return { label: '归档', tone: 'warning', bar: 'bg-amber-500' }
    default: return { label: '未知', tone: 'neutral', bar: 'bg-neutral-300' }
  }
}

const totalPages = computed(() => Math.max(1, Math.ceil(projectStore.total / pageSize)))

async function loadProjects() {
  await projectStore.fetchList({
    page: currentPage.value,
    size: pageSize,
    status: statusFilter.value,
    keyword: searchKeyword.value || undefined,
  })
}

function onSearch() {
  currentPage.value = 1
  loadProjects()
}

function onStatusChange(status: number | undefined) {
  statusFilter.value = status
  currentPage.value = 1
  loadProjects()
}

function goToDetail(project: Project, suffix = '') {
  projectStore.switchProject(project)
  router.push(`/projects/${project.id}${suffix}`)
}

async function handleActivate(project: Project) {
  if (activatingId.value) return
  activatingId.value = project.id
  try {
    await projectStore.update(project.id, { status: 1 })
    toast.success(`项目「${project.name}」已设为活跃`)
    await loadProjects()
  } catch (e) {
    toast.error((e as Error).message || '设为活跃失败')
  } finally {
    activatingId.value = null
  }
}

async function handleDelete(project: Project) {
  const ok = await confirm(
    `项目「${project.name}」归档后不再展示在活跃列表，可随时通过筛选查看。`,
    '归档项目',
    { type: 'warning', confirmText: '归档', danger: true },
  )
  if (!ok) return
  deletingId.value = project.id
  try {
    await projectStore.remove(project.id)
    toast.success('项目已归档')
  } catch (e) {
    toast.error((e as Error).message || '归档失败')
  } finally {
    deletingId.value = null
  }
}

function handleCreated(project: Project) {
  showCreateModal.value = false
  toast.success('项目创建成功')
  projectStore.switchProject(project)
  router.push(`/projects/${project.id}`)
}

function goToPage(page: number) {
  currentPage.value = page
  loadProjects()
}

onMounted(() => {
  if (route.query.create === '1' && canEditContent.value) {
    showCreateModal.value = true
    void router.replace('/projects')
  }
  loadProjects().catch(() => {})
})
</script>

<template>
  <div class="w-full">
    <!-- ====== 通栏点阵页头 + 内嵌筛选条 ====== -->
    <section class="bg-[color:var(--color-surface)] bg-cf-dots border-b border-[color:var(--color-border)]">
      <div class="max-w-[1360px] mx-auto px-4 sm:px-6 lg:px-8 pt-8">
        <div class="flex flex-wrap items-end justify-between gap-4 pb-6">
          <div>
            <p class="text-[11px] font-mono font-semibold uppercase tracking-[0.14em] text-brand-600 dark:text-brand-400">
              WORKSPACE / PROJECTS
            </p>
            <h1 class="text-2xl sm:text-[32px] font-bold tracking-[-0.025em] text-neutral-900 dark:text-white mt-1">
              分析项目
            </h1>
            <p class="text-sm text-neutral-500 dark:text-neutral-400 mt-1">
              集中管理你的市场研究项目、监控关键词与生命周期状态（共 {{ projectStore.total }} 个）。
            </p>
          </div>
          <AppButton v-if="canEditContent" variant="primary" size="lg" @click="showCreateModal = true">
            <PlusIcon class="w-4 h-4" />新建分析项目
          </AppButton>
        </div>

        <!-- 页头底部筛选与视图切换条 -->
        <div class="flex flex-wrap items-center justify-between gap-3 pt-2 border-t border-[color:var(--color-border)]">
          <!-- 状态 Tabs（下划线风格） -->
          <div class="flex items-center gap-1 -mb-px">
            <button
              v-for="opt in statusOptions"
              :key="opt.value ?? '_all'"
              type="button"
              :class="[
                'relative px-3.5 py-2.5 text-xs font-medium transition-colors',
                statusFilter === opt.value
                  ? 'text-brand-600 dark:text-brand-400 font-semibold'
                  : 'text-neutral-500 hover:text-neutral-900 dark:hover:text-white',
              ]"
              @click="onStatusChange(opt.value)"
            >
              {{ opt.label }}
              <span
                v-if="statusFilter === opt.value"
                class="absolute bottom-0 inset-x-1 h-[2px] bg-brand-500"
              />
            </button>
          </div>

          <!-- 右侧搜索 + 列表/卡片切换 -->
          <div class="flex items-center gap-2 py-2 w-full sm:w-auto">
            <div class="relative flex-1 sm:w-64">
              <MagnifyingGlassIcon class="absolute left-3 top-1/2 -translate-y-1/2 w-4 h-4 text-neutral-400 pointer-events-none" />
              <input
                v-model="searchKeyword"
                type="text"
                placeholder="搜索项目名称或描述…"
                class="w-full h-8 pl-9 pr-3 rounded-md bg-[color:var(--color-canvas)] border border-[color:var(--color-border-strong)] focus:bg-[color:var(--color-surface)] focus:border-brand-500 focus:ring-2 focus:ring-brand-500/20 focus:outline-none text-xs transition-colors"
                @keyup.enter="onSearch"
              />
            </div>

            <div class="inline-flex items-center p-0.5 rounded-md border border-[color:var(--color-border)] bg-[color:var(--color-canvas)]">
              <button
                type="button"
                :class="[
                  'p-1.5 rounded transition-colors',
                  viewMode === 'list'
                    ? 'bg-[color:var(--color-surface)] text-brand-600 dark:text-brand-400 shadow-card'
                    : 'text-neutral-400 hover:text-neutral-700 dark:hover:text-neutral-200',
                ]"
                title="宽幅列表视图"
                @click="viewMode = 'list'"
              >
                <Bars3BottomLeftIcon class="w-4 h-4" />
              </button>
              <button
                type="button"
                :class="[
                  'p-1.5 rounded transition-colors',
                  viewMode === 'grid'
                    ? 'bg-[color:var(--color-surface)] text-brand-600 dark:text-brand-400 shadow-card'
                    : 'text-neutral-400 hover:text-neutral-700 dark:hover:text-neutral-200',
                ]"
                title="网格卡片视图"
                @click="viewMode = 'grid'"
              >
                <Squares2X2Icon class="w-4 h-4" />
              </button>
            </div>
          </div>
        </div>
      </div>
    </section>

    <!-- ====== 项目主体列表 ====== -->
    <div class="max-w-[1360px] mx-auto px-4 sm:px-6 lg:px-8 py-8">
      <!-- 加载态 -->
      <div v-if="projectStore.loading" class="space-y-3">
        <div
          v-for="i in 3"
          :key="i"
          class="rounded-lg border border-[color:var(--color-border)] bg-[color:var(--color-surface)] p-5"
        >
          <AppSkeleton height="18px" width="40%" />
          <AppSkeleton class="mt-3" height="12px" width="65%" />
        </div>
      </div>

      <!-- 空态 -->
      <div
        v-else-if="!projectStore.hasProjects"
        class="rounded-lg border border-[color:var(--color-border)] bg-[color:var(--color-surface)] p-12 text-center"
      >
        <AppEmpty
          :icon="FolderOpenIcon"
          size="lg"
          title="还没有匹配的分析项目"
          :description="searchKeyword || statusFilter !== undefined ? '试试切换状态筛选或清空搜索关键词' : '输入目标市场关键词，创建你的第一个市场洞察项目'"
        >
          <template #action>
            <AppButton v-if="canEditContent" variant="primary" size="lg" @click="showCreateModal = true">
              <PlusIcon class="w-4 h-4" />创建第一个项目
            </AppButton>
          </template>
        </AppEmpty>
      </div>

      <template v-else>
        <!-- 模式 A：宽幅编辑列表（默认，信息密度高且饱满无空白浪费） -->
        <div
          v-if="viewMode === 'list'"
          class="border border-[color:var(--color-border)] rounded-lg bg-[color:var(--color-surface)] overflow-hidden divide-y divide-[color:var(--color-border)]"
        >
          <div
            v-for="project in projectStore.projectList"
            :key="project.id"
            class="group relative flex flex-col lg:flex-row lg:items-center justify-between gap-5 p-5 sm:p-6 hover:bg-[color:var(--color-canvas)] transition-colors cursor-pointer"
            @click="goToDetail(project)"
          >
            <!-- 左侧状态指示竖条 -->
            <div :class="['absolute inset-y-0 left-0 w-[3px]', statusBadge(project.status).bar]" />

            <div class="min-w-0 flex-1 pl-1">
              <div class="flex items-center gap-2.5 flex-wrap">
                <h3 class="text-base font-bold text-neutral-900 dark:text-white group-hover:text-brand-600 dark:group-hover:text-brand-400 transition-colors">
                  {{ project.name }}
                </h3>
                <AppBadge :tone="statusBadge(project.status).tone" dot>
                  {{ statusBadge(project.status).label }}
                </AppBadge>
                <AppBadge tone="brand" outline>{{ project.industry }}</AppBadge>
                <span class="text-xs text-neutral-400">· {{ project.targetMarket }}</span>
              </div>

              <p
                v-if="project.description"
                class="text-xs text-neutral-500 dark:text-neutral-400 mt-1.5 line-clamp-2 max-w-3xl leading-relaxed"
              >
                {{ project.description }}
              </p>

              <div class="flex items-center gap-2 flex-wrap mt-3">
                <span
                  v-for="kw in (project.keywords || []).slice(0, 6)"
                  :key="kw"
                  class="px-2 py-0.5 rounded bg-[color:var(--color-surface-muted)] text-neutral-600 dark:text-neutral-300 text-[11px] font-mono"
                >
                  #{{ kw }}
                </span>
                <span
                  v-if="(project.keywords?.length || 0) > 6"
                  class="text-[11px] font-mono text-neutral-400"
                >
                  +{{ project.keywords.length - 6 }}
                </span>
                <span class="text-[11px] text-neutral-400 inline-flex items-center gap-1 ml-1">
                  <CalendarDaysIcon class="w-3.5 h-3.5" />
                  {{ new Date(project.createdAt).toLocaleDateString('zh-CN') }}
                </span>
              </div>
            </div>

            <!-- 右侧操作簇 -->
            <div class="flex items-center gap-2 flex-wrap flex-shrink-0 pl-1 lg:pl-0">
              <AppButton
                v-if="canEditContent && project.status !== 1"
                variant="primary"
                size="sm"
                :loading="activatingId === project.id"
                @click.stop="handleActivate(project)"
              >
                <CheckCircleIcon class="w-3.5 h-3.5" />
                {{ project.status === 2 ? '恢复活跃' : '设为活跃' }}
              </AppButton>

              <AppButton
                v-if="FEATURES.trendDashboard"
                variant="secondary"
                size="sm"
                @click.stop="goToDetail(project, '/dashboard')"
              >
                趋势监测
              </AppButton>

              <AppButton
                variant="secondary"
                size="sm"
                @click.stop="goToDetail(project, '/insights')"
              >
                AI 洞察
              </AppButton>

              <button
                type="button"
                class="inline-flex items-center gap-1 h-8 px-2.5 rounded-md text-xs font-semibold text-brand-600 dark:text-brand-400 hover:bg-brand-50 dark:hover:bg-brand-500/15 transition-colors"
                @click.stop="goToDetail(project)"
              >
                <span>进入</span>
                <ArrowRightIcon class="w-3.5 h-3.5" />
              </button>

              <button
                v-if="canManageTeam && project.status !== 2"
                type="button"
                class="p-1.5 rounded-md text-neutral-400 hover:text-red-600 hover:bg-red-50 dark:hover:bg-red-500/15 transition-colors"
                :disabled="deletingId === project.id"
                title="归档项目"
                @click.stop="handleDelete(project)"
              >
                <TrashIcon class="w-4 h-4" />
              </button>
            </div>
          </div>
        </div>

        <!-- 模式 B：网格卡片视图 -->
        <div v-else class="grid grid-cols-1 md:grid-cols-2 xl:grid-cols-3 gap-4">
          <div
            v-for="project in projectStore.projectList"
            :key="project.id"
            class="group rounded-lg bg-[color:var(--color-surface)] border border-[color:var(--color-border)] hover:border-brand-500 p-5 flex flex-col transition-colors cursor-pointer"
            @click="goToDetail(project)"
          >
            <div class="flex items-start justify-between gap-3 mb-2.5">
              <h3 class="font-bold text-[15px] text-neutral-900 dark:text-white truncate group-hover:text-brand-600 dark:group-hover:text-brand-400 transition-colors">
                {{ project.name }}
              </h3>
              <AppBadge :tone="statusBadge(project.status).tone" dot>
                {{ statusBadge(project.status).label }}
              </AppBadge>
            </div>
            <p v-if="project.description" class="text-xs text-neutral-500 dark:text-neutral-400 line-clamp-2 mb-3">
              {{ project.description }}
            </p>
            <div class="flex items-center gap-2 mb-3 flex-wrap">
              <AppBadge tone="brand" outline>{{ project.industry }}</AppBadge>
              <span class="text-xs text-neutral-500">{{ project.targetMarket }}</span>
            </div>
            <div v-if="project.keywords?.length" class="flex flex-wrap gap-1 mb-4">
              <span
                v-for="kw in project.keywords.slice(0, 4)"
                :key="kw"
                class="text-[11px] font-mono px-1.5 py-0.5 rounded bg-[color:var(--color-surface-muted)] text-neutral-600 dark:text-neutral-300"
              >
                #{{ kw }}
              </span>
            </div>
            <div class="mt-auto pt-3 border-t border-[color:var(--color-border)] flex items-center justify-between gap-2">
              <span class="text-[11px] text-neutral-400">
                {{ new Date(project.createdAt).toLocaleDateString('zh-CN') }}
              </span>
              <div class="flex items-center gap-1.5">
                <button
                  v-if="canEditContent && project.status !== 1"
                  type="button"
                  class="px-2 py-0.5 rounded text-[11px] font-semibold text-emerald-700 dark:text-emerald-300 bg-emerald-50 dark:bg-emerald-500/15"
                  @click.stop="handleActivate(project)"
                >
                  {{ project.status === 2 ? '恢复活跃' : '设为活跃' }}
                </button>
                <button
                  v-if="FEATURES.trendDashboard"
                  type="button"
                  class="px-2 py-0.5 rounded text-[11px] font-semibold text-brand-600 dark:text-brand-400 hover:bg-brand-50 dark:hover:bg-brand-500/15"
                  @click.stop="goToDetail(project, '/dashboard')"
                >
                  趋势
                </button>
                <button
                  type="button"
                  class="px-2 py-0.5 rounded text-[11px] font-medium text-neutral-600 dark:text-neutral-300 hover:bg-[color:var(--color-surface-muted)]"
                  @click.stop="goToDetail(project, '/insights')"
                >
                  洞察
                </button>
              </div>
            </div>
          </div>
        </div>

        <!-- 新建引导虚线栏（项目较少时保持画面均衡与行动感） -->
        <button
          v-if="canEditContent && projectStore.projectList.length < 4 && !searchKeyword"
          type="button"
          class="mt-4 w-full rounded-lg border border-dashed border-[color:var(--color-border-strong)] hover:border-brand-500 bg-transparent hover:bg-brand-50/35 dark:hover:bg-brand-500/[0.05] py-4 px-5 flex items-center justify-center gap-2 text-xs font-semibold text-neutral-500 hover:text-brand-600 dark:hover:text-brand-400 transition-colors"
          @click="showCreateModal = true"
        >
          <PlusIcon class="w-4 h-4" />
          <span>开启一个新的市场赛道分析项目</span>
        </button>

        <!-- 分页 -->
        <div v-if="totalPages > 1" class="flex items-center justify-center gap-1 mt-8">
          <button
            v-for="p in totalPages"
            :key="p"
            type="button"
            :class="[
              'min-w-[34px] h-8 px-2.5 text-xs font-semibold rounded-md transition-colors',
              p === currentPage
                ? 'bg-brand-500 text-white'
                : 'text-neutral-600 dark:text-neutral-300 hover:bg-[color:var(--color-surface-muted)]',
            ]"
            @click="goToPage(p)"
          >
            {{ p }}
          </button>
        </div>
      </template>
    </div>

    <ProjectCreateModal
      v-if="showCreateModal"
      @close="showCreateModal = false"
      @created="handleCreated"
    />
  </div>
</template>

<style scoped>
.line-clamp-2 {
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
</style>
