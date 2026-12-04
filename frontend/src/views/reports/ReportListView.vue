<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import dayjs from 'dayjs'
import {
  Dialog,
  DialogPanel,
  DialogTitle,
  TransitionChild,
  TransitionRoot,
} from '@headlessui/vue'
import {
  ArrowPathIcon,
  DocumentTextIcon,
  MagnifyingGlassIcon,
  PlusIcon,
  XMarkIcon,
} from '@heroicons/vue/24/outline'
import AppBadge from '@/components/ui/AppBadge.vue'
import AppButton from '@/components/ui/AppButton.vue'
import AppCard from '@/components/ui/AppCard.vue'
import AppEmpty from '@/components/ui/AppEmpty.vue'
import AppSkeleton from '@/components/ui/AppSkeleton.vue'
import PageHeader from '@/components/ui/PageHeader.vue'
import { reportApi, templateApi } from '@/api/report'
import { projectApi } from '@/api/project'
import { REPORT_TEMPLATE_NAMES } from '@/utils/reportBlocks'
import { usePermission } from '@/composables/usePermission'
import { toast } from '@/utils/feedback'
import type { Project } from '@/types/project'
import type { ReportSummary, ReportTemplate } from '@/types/report'

const router = useRouter()
// 查看者只读：隐藏新建报告入口
const { canEditContent } = usePermission()

const PAGE_SIZE = 12

const reports = ref<ReportSummary[]>([])
const loading = ref(false)
const error = ref('')
const page = ref(1)
const total = ref(0)
const keyword = ref('')
const statusFilter = ref('')

const statusOptions = [
  { value: '', label: '全部' },
  { value: 'draft', label: '草稿' },
  { value: 'published', label: '已发布' },
  { value: 'archived', label: '已归档' },
]

const totalPages = computed(() => Math.max(1, Math.ceil(total.value / PAGE_SIZE)))

function templateName(code: string | null): string {
  return REPORT_TEMPLATE_NAMES[code ?? ''] ?? code ?? '无模板'
}

function statusMeta(status: ReportSummary['status']): {
  label: string
  tone: 'neutral' | 'success' | 'warning'
} {
  switch (status) {
    case 'draft':
      return { label: '草稿', tone: 'neutral' }
    case 'published':
      return { label: '已发布', tone: 'success' }
    case 'archived':
      return { label: '已归档', tone: 'warning' }
    default:
      return { label: '未知', tone: 'neutral' }
  }
}

function formatTime(value: string): string {
  return dayjs(value).format('YYYY-MM-DD HH:mm')
}

async function loadReports(): Promise<void> {
  loading.value = true
  error.value = ''
  try {
    const result = await reportApi.list({
      page: page.value,
      size: PAGE_SIZE,
      keyword: keyword.value.trim() || undefined,
      status: statusFilter.value || undefined,
    })
    reports.value = result.records ?? []
    total.value = result.total ?? 0
  } catch (e: unknown) {
    error.value = e instanceof Error && e.message ? e.message : '报告列表加载失败'
  } finally {
    loading.value = false
  }
}

function onSearch(): void {
  page.value = 1
  void loadReports()
}

function onStatusChange(): void {
  page.value = 1
  void loadReports()
}

function goToPage(target: number): void {
  if (target < 1 || target > totalPages.value) return
  page.value = target
  void loadReports()
}

function goToEdit(report: ReportSummary): void {
  void router.push(`/reports/${report.id}/edit`)
}

// ===== 创建弹窗 =====
const createDialogOpen = ref(false)
const createSubmitting = ref(false)
const createDialogError = ref('')

const createForm = reactive<{
  title: string
  projectId: number | undefined
  templateCode: string
}>({
  title: '',
  projectId: undefined,
  templateCode: '',
})

const projectOptions = ref<Project[]>([])
const projectLoading = ref(false)
const projectError = ref('')

const templateOptions = ref<ReportTemplate[]>([])
const templateLoading = ref(false)
const templateError = ref('')

function openCreateDialog(): void {
  if (!canEditContent.value) return
  createForm.title = ''
  createForm.projectId = undefined
  createForm.templateCode = ''
  createDialogError.value = ''
  createDialogOpen.value = true
  void loadProjectsForCreate()
  void loadTemplatesForCreate()
}

async function loadProjectsForCreate(): Promise<void> {
  projectLoading.value = true
  projectError.value = ''
  try {
    const result = await projectApi.list({ page: 1, size: 100 })
    projectOptions.value = (result.records ?? []).filter((project) => project.status !== 2)
  } catch (e: unknown) {
    projectError.value = e instanceof Error && e.message ? e.message : '项目加载失败'
  } finally {
    projectLoading.value = false
  }
}

async function loadTemplatesForCreate(): Promise<void> {
  templateLoading.value = true
  templateError.value = ''
  try {
    const list = await templateApi.list()
    templateOptions.value = list ?? []
    const preferred =
      templateOptions.value.find((template) => template.code === 'full_analysis') ??
      templateOptions.value[0]
    if (preferred && !createForm.templateCode) {
      createForm.templateCode = preferred.code
    }
  } catch (e: unknown) {
    templateError.value = e instanceof Error && e.message ? e.message : '模板加载失败'
  } finally {
    templateLoading.value = false
  }
}

function closeCreateDialog(): void {
  if (createSubmitting.value) return
  createDialogOpen.value = false
}

async function submitCreate(): Promise<void> {
  if (createSubmitting.value) return
  const title = createForm.title.trim()
  if (!title) {
    toast.warning('请输入报告标题')
    return
  }
  if (title.length > 200) {
    toast.warning('报告标题不能超过 200 个字符')
    return
  }
  if (createForm.projectId === undefined) {
    toast.warning('请选择所属项目')
    return
  }

  createSubmitting.value = true
  createDialogError.value = ''
  try {
    const report = await reportApi.create({
      projectId: createForm.projectId,
      title,
      templateCode: createForm.templateCode || undefined,
    })
    createDialogOpen.value = false
    toast.success('报告已创建')
    await router.push(`/reports/${report.id}/edit`)
  } catch (e: unknown) {
    const message = e instanceof Error && e.message ? e.message : '报告创建失败'
    createDialogError.value = message
    toast.error(message)
  } finally {
    createSubmitting.value = false
  }
}

onMounted(() => {
  void loadReports()
})
</script>

<template>
  <div class="mx-auto max-w-[1400px]">
    <PageHeader title="报告" subtitle="管理 AI 分析报告，进入编辑器继续完善内容">
      <template #actions>
        <AppButton v-if="canEditContent" variant="gradient" @click="openCreateDialog">
          <PlusIcon class="h-4 w-4" />新建报告
        </AppButton>
      </template>
    </PageHeader>

    <!-- 工具栏：关键词 + 状态筛选 -->
    <AppCard padding="sm" class="mb-5">
      <div class="flex flex-wrap items-center gap-3">
        <div class="relative min-w-[220px] max-w-md flex-1">
          <MagnifyingGlassIcon
            class="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-neutral-400"
          />
          <input
            v-model="keyword"
            type="text"
            placeholder="搜索报告标题…"
            class="w-full rounded-md border border-transparent bg-[color:var(--color-surface-muted)] py-2 pl-9 pr-3 text-sm transition-all hover:border-[color:var(--color-border)] focus:border-brand-500 focus:bg-[color:var(--color-surface)] focus:outline-none focus:ring-2 focus:ring-brand-500/15"
            @keyup.enter="onSearch"
          />
        </div>
        <AppButton variant="secondary" @click="onSearch">搜索</AppButton>
        <select
          v-model="statusFilter"
          class="rounded-md border border-[color:var(--color-border)] bg-[color:var(--color-surface)] px-3 py-2 text-sm focus:border-brand-500 focus:outline-none focus:ring-2 focus:ring-brand-500/15"
          @change="onStatusChange"
        >
          <option v-for="opt in statusOptions" :key="opt.value || '_all'" :value="opt.value">
            {{ opt.label }}
          </option>
        </select>
      </div>
    </AppCard>

    <!-- 加载态 -->
    <div v-if="loading" class="grid grid-cols-1 gap-4 md:grid-cols-2 xl:grid-cols-3">
      <AppCard v-for="i in 6" :key="i">
        <AppSkeleton height="18px" width="70%" />
        <AppSkeleton class="mt-3" height="12px" width="40%" />
        <AppSkeleton class="mt-4" :rows="2" height="10px" />
      </AppCard>
    </div>

    <!-- 错误态 -->
    <AppCard v-else-if="error" padding="lg">
      <div class="flex flex-col items-center justify-center gap-3 py-10 text-center">
        <p class="text-sm text-red-500 dark:text-red-400">{{ error }}</p>
        <AppButton variant="secondary" @click="loadReports">
          <ArrowPathIcon class="h-4 w-4" />重试
        </AppButton>
      </div>
    </AppCard>

    <!-- 空态 -->
    <AppCard v-else-if="reports.length === 0" padding="lg">
      <AppEmpty
        :icon="DocumentTextIcon"
        size="lg"
        title="还没有报告"
        :description="
          keyword || statusFilter
            ? '没有匹配的报告，试试调整筛选条件'
            : '选择一个项目与模板，创建你的第一份市场分析报告'
        "
      >
        <template #action>
          <AppButton v-if="canEditContent" variant="gradient" size="lg" @click="openCreateDialog">
            <PlusIcon class="h-4 w-4" />新建报告
          </AppButton>
        </template>
      </AppEmpty>
    </AppCard>

    <!-- 报告网格 -->
    <div v-else class="grid grid-cols-1 gap-4 md:grid-cols-2 xl:grid-cols-3">
      <AppCard
        v-for="report in reports"
        :key="report.id"
        hoverable
        class="group flex flex-col"
        @click="goToEdit(report)"
      >
        <div class="mb-3 flex items-start justify-between gap-3">
          <div class="min-w-0 flex-1">
            <h3
              class="truncate text-[15px] font-semibold text-neutral-900 transition-colors group-hover:text-brand-600 dark:text-neutral-100 dark:group-hover:text-brand-400"
            >
              {{ report.title }}
            </h3>
            <p class="mt-1 truncate text-xs text-neutral-500 dark:text-neutral-400">
              {{ templateName(report.templateCode) }}
            </p>
          </div>
          <AppBadge :tone="statusMeta(report.status).tone" dot>
            {{ statusMeta(report.status).label }}
          </AppBadge>
        </div>

        <div
          class="mt-auto flex items-center justify-between border-t border-[color:var(--color-border)] pt-3 text-[11px] text-neutral-500 dark:text-neutral-400"
        >
          <span>版本 v{{ report.version }}</span>
          <span>更新于 {{ formatTime(report.updatedAt) }}</span>
        </div>
      </AppCard>
    </div>

    <!-- 分页 -->
    <div
      v-if="!loading && !error && totalPages > 1"
      class="mt-8 flex items-center justify-center gap-3"
    >
      <AppButton
        variant="secondary"
        size="sm"
        :disabled="page <= 1"
        @click="goToPage(page - 1)"
      >
        上一页
      </AppButton>
      <span class="text-sm text-neutral-500 dark:text-neutral-400">
        第 {{ page }} / {{ totalPages }} 页
      </span>
      <AppButton
        variant="secondary"
        size="sm"
        :disabled="page >= totalPages"
        @click="goToPage(page + 1)"
      >
        下一页
      </AppButton>
    </div>

    <!-- 创建报告弹窗 -->
    <Teleport to="body">
      <TransitionRoot as="template" :show="createDialogOpen">
        <Dialog as="div" class="relative z-[1000]" @close="closeCreateDialog">
          <TransitionChild
            as="template"
            enter="duration-200 ease-out"
            enter-from="opacity-0"
            enter-to="opacity-100"
            leave="duration-150 ease-in"
            leave-from="opacity-100"
            leave-to="opacity-0"
          >
            <div class="fixed inset-0 bg-neutral-900/60 backdrop-blur-sm" />
          </TransitionChild>

          <div class="fixed inset-0 overflow-y-auto">
            <div class="flex min-h-full items-center justify-center p-4">
              <TransitionChild
                as="template"
                enter="duration-200 ease-out"
                enter-from="opacity-0 scale-95 translate-y-2"
                enter-to="opacity-100 scale-100 translate-y-0"
                leave="duration-150 ease-in"
                leave-from="opacity-100 scale-100 translate-y-0"
                leave-to="opacity-0 scale-95 translate-y-2"
              >
                <DialogPanel
                  class="relative w-full max-w-lg overflow-hidden rounded-2xl border border-[color:var(--color-border)] bg-[color:var(--color-surface-elevated)] shadow-overlay"
                >
                  <div
                    class="flex items-start justify-between border-b border-[color:var(--color-border)] px-6 py-5"
                  >
                    <div>
                      <DialogTitle
                        as="h3"
                        class="text-base font-semibold text-neutral-900 dark:text-neutral-100"
                      >
                        新建报告
                      </DialogTitle>
                      <p class="mt-0.5 text-xs text-neutral-500">
                        选择项目与模板，创建后自动进入编辑器
                      </p>
                    </div>
                    <button
                      type="button"
                      class="rounded p-1 text-neutral-400 hover:bg-neutral-100 hover:text-neutral-700 dark:hover:bg-neutral-800 dark:hover:text-neutral-200"
                      aria-label="关闭"
                      @click="closeCreateDialog"
                    >
                      <XMarkIcon class="h-5 w-5" />
                    </button>
                  </div>

                  <div class="space-y-4 px-6 py-5">
                    <!-- 标题 -->
                    <div>
                      <label
                        class="mb-1.5 block text-[13px] font-medium text-neutral-700 dark:text-neutral-300"
                      >
                        报告标题 <span class="text-red-500">*</span>
                      </label>
                      <input
                        v-model="createForm.title"
                        type="text"
                        maxlength="200"
                        placeholder="例如：2026 年 AI 客服市场分析报告"
                        class="w-full rounded-md border border-[color:var(--color-border)] bg-[color:var(--color-surface)] px-3.5 py-2.5 text-sm focus:border-brand-500 focus:outline-none focus:ring-2 focus:ring-brand-500/15"
                      />
                      <p class="mt-1.5 text-xs text-neutral-400">
                        {{ createForm.title.length }} / 200
                      </p>
                    </div>

                    <!-- 项目 -->
                    <div>
                      <label
                        class="mb-1.5 block text-[13px] font-medium text-neutral-700 dark:text-neutral-300"
                      >
                        所属项目 <span class="text-red-500">*</span>
                      </label>
                      <select
                        v-model="createForm.projectId"
                        :disabled="projectLoading || projectOptions.length === 0"
                        class="w-full rounded-md border border-[color:var(--color-border)] bg-[color:var(--color-surface)] px-3.5 py-2.5 text-sm focus:border-brand-500 focus:outline-none focus:ring-2 focus:ring-brand-500/15 disabled:cursor-not-allowed disabled:opacity-60"
                      >
                        <option :value="undefined" disabled>请选择项目</option>
                        <option
                          v-for="project in projectOptions"
                          :key="project.id"
                          :value="project.id"
                        >
                          {{ project.name }}
                        </option>
                      </select>
                      <p v-if="projectLoading" class="mt-1.5 text-xs text-neutral-400">
                        正在加载项目…
                      </p>
                      <p v-else-if="projectError" class="mt-1.5 text-xs text-red-500">
                        {{ projectError }}
                        <button type="button" class="underline" @click="loadProjectsForCreate">
                          重试
                        </button>
                      </p>
                      <p
                        v-else-if="projectOptions.length === 0"
                        class="mt-1.5 text-xs text-amber-600 dark:text-amber-400"
                      >
                        暂无可用项目，请先创建项目后再新建报告。
                      </p>
                    </div>

                    <!-- 模板 -->
                    <div>
                      <label
                        class="mb-1.5 block text-[13px] font-medium text-neutral-700 dark:text-neutral-300"
                      >
                        报告模板
                      </label>
                      <select
                        v-model="createForm.templateCode"
                        :disabled="templateLoading || templateOptions.length === 0"
                        class="w-full rounded-md border border-[color:var(--color-border)] bg-[color:var(--color-surface)] px-3.5 py-2.5 text-sm focus:border-brand-500 focus:outline-none focus:ring-2 focus:ring-brand-500/15 disabled:cursor-not-allowed disabled:opacity-60"
                      >
                        <option v-for="template in templateOptions" :key="template.id" :value="template.code">
                          {{ template.name }}
                        </option>
                      </select>
                      <p v-if="templateLoading" class="mt-1.5 text-xs text-neutral-400">
                        正在加载模板…
                      </p>
                      <p v-else-if="templateError" class="mt-1.5 text-xs text-red-500">
                        {{ templateError }}
                        <button type="button" class="underline" @click="loadTemplatesForCreate">
                          重试
                        </button>
                      </p>
                      <p v-else-if="templateOptions.length === 0" class="mt-1.5 text-xs text-neutral-400">
                        暂无模板，将创建空白报告。
                      </p>
                    </div>

                    <p v-if="createDialogError" class="text-sm text-red-500">
                      {{ createDialogError }}
                    </p>
                  </div>

                  <div
                    class="flex items-center justify-end gap-2 border-t border-[color:var(--color-border)] bg-[color:var(--color-surface-muted)]/40 px-6 py-4"
                  >
                    <AppButton variant="ghost" :disabled="createSubmitting" @click="closeCreateDialog">
                      取消
                    </AppButton>
                    <AppButton
                      variant="gradient"
                      :loading="createSubmitting"
                      :disabled="createSubmitting"
                      @click="submitCreate"
                    >
                      {{ createSubmitting ? '创建中…' : '创建报告' }}
                    </AppButton>
                  </div>
                </DialogPanel>
              </TransitionChild>
            </div>
          </div>
        </Dialog>
      </TransitionRoot>
    </Teleport>
  </div>
</template>
