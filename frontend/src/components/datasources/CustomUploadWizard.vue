<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import {
  Dialog,
  DialogPanel,
  DialogTitle,
  Tab,
  TabGroup,
  TabList,
  TabPanel,
  TabPanels,
  TransitionChild,
  TransitionRoot,
} from '@headlessui/vue'
import {
  ChevronLeftIcon,
  ChevronRightIcon,
  CloudArrowUpIcon,
  DocumentTextIcon,
  ExclamationCircleIcon,
  XMarkIcon,
} from '@heroicons/vue/24/outline'
import AppBadge from '@/components/ui/AppBadge.vue'
import AppButton from '@/components/ui/AppButton.vue'
import { projectApi } from '@/api/project'
import { useDataSources } from '@/composables/useDataSources'
import { toast } from '@/utils/feedback'
import type { CustomParseResult, CustomUploadResult } from '@/types/datasource'
import type { Project } from '@/types/project'

const props = defineProps<{
  open: boolean
}>()

const emit = defineEmits<{
  close: []
  uploaded: []
}>()

const { parseUpload, uploadCustom } = useDataSources()

/** 列映射的三个业务字段，与后端 REQUIRED_MAPPING_KEYS 保持一致 */
type MappingKey = 'keyword' | 'value' | 'date'

const MAPPING_FIELDS: Array<{ key: MappingKey; label: string; hint: string }> = [
  { key: 'keyword', label: '关键词列', hint: '对应数据的搜索词 / 主题名称，不能为空' },
  { key: 'value', label: '数值列', hint: '指标数值，必须可以解析为数字' },
  { key: 'date', label: '日期列', hint: '支持 yyyy-MM-dd 等常见日期格式' },
]

const STEPS = ['选择文件', '配置映射', '预览导入']

const MAX_FILE_SIZE = 10 * 1024 * 1024
const ACCEPTED_EXTENSIONS = ['.csv', '.xlsx', '.xls', '.json']
const PREVIEW_LIMIT = 10

/** 每次打开/关闭递增，用于丢弃关闭前发出、打开后才返回的异步结果 */
let runId = 0

const step = ref(0)
const projects = ref<Project[]>([])
const projectsLoading = ref(false)
const projectsError = ref('')
const selectedProjectId = ref<number | null>(null)

const file = ref<File | null>(null)
const parsing = ref(false)
const dragging = ref(false)
let dragDepth = 0

const parseResult = ref<CustomParseResult | null>(null)
const mapping = ref<Record<MappingKey, string>>({ keyword: '', value: '', date: '' })

const uploading = ref(false)
const uploadProgress = ref(0)
const uploadResult = ref<CustomUploadResult | null>(null)
const uploadError = ref('')

const fileInputRef = ref<HTMLInputElement | null>(null)

const selectedProject = computed(
  () => projects.value.find((project) => project.id === selectedProjectId.value) ?? null,
)

const mappingValues = computed(() => [
  mapping.value.keyword,
  mapping.value.value,
  mapping.value.date,
])

/** 三个映射列都必须已选择且互不相同 */
const mappingValid = computed(
  () =>
    mappingValues.value.every((value) => Boolean(value)) && new Set(mappingValues.value).size === 3,
)

/** 只有解析成功后才能进入映射页，映射有效后才能进入预览页 */
const maxStep = computed(() => {
  if (!parseResult.value) return 0
  return mappingValid.value ? 2 : 1
})

/** 未选择项目、解析中或上传中都不允许选择新文件 */
const canSelectFile = computed(
  () => Boolean(selectedProjectId.value) && !parsing.value && !uploading.value,
)

const previewRows = computed(() => (parseResult.value?.preview ?? []).slice(0, PREVIEW_LIMIT))

const totalRows = computed(() => parseResult.value?.totalRows ?? 0)

function getErrorMessage(error: unknown): string {
  return error instanceof Error && error.message ? error.message : '操作失败，请稍后重试'
}

function formatSize(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`
}

function resetState(): void {
  runId++
  step.value = 0
  projects.value = []
  projectsLoading.value = false
  projectsError.value = ''
  selectedProjectId.value = null
  file.value = null
  parsing.value = false
  dragging.value = false
  dragDepth = 0
  parseResult.value = null
  mapping.value = { keyword: '', value: '', date: '' }
  uploading.value = false
  uploadProgress.value = 0
  uploadResult.value = null
  uploadError.value = ''
  if (fileInputRef.value) fileInputRef.value.value = ''
}

// 打开时重新加载项目并重置向导；关闭时清空所有中间状态
watch(
  () => props.open,
  (open) => {
    resetState()
    if (open) void loadProjects(runId)
  },
  { immediate: true },
)

async function loadProjects(current: number): Promise<void> {
  projectsLoading.value = true
  projectsError.value = ''
  try {
    // 加载当前管理员的全部项目，再排除归档项目（status=2）
    // 后端创建项目默认是草稿（status=0），不能只查 status=1，否则没有可选项目
    const page = await projectApi.list({ page: 1, size: 100 })
    if (current !== runId) return
    projects.value = (page.records ?? []).filter((project) => project.status !== 2)
    if (projects.value.length > 0) {
      const stillExists = projects.value.some((project) => project.id === selectedProjectId.value)
      selectedProjectId.value = stillExists ? selectedProjectId.value : projects.value[0].id
    } else {
      selectedProjectId.value = null
    }
  } catch (error) {
    if (current !== runId) return
    projects.value = []
    selectedProjectId.value = null
    projectsError.value = getErrorMessage(error)
    toast.error(`项目列表加载失败：${projectsError.value}`)
  } finally {
    if (current === runId) projectsLoading.value = false
  }
}

function retryLoadProjects(): void {
  void loadProjects(runId)
}

function validateFile(candidate: File): string | null {
  const name = candidate.name.toLowerCase()
  if (!ACCEPTED_EXTENSIONS.some((extension) => name.endsWith(extension))) {
    return '不支持的文件格式，仅支持 CSV、Excel（.xlsx/.xls）或 JSON'
  }
  if (candidate.size === 0) return '文件内容为空，请重新选择'
  if (candidate.size > MAX_FILE_SIZE) return '文件超过 10MB，请压缩后再上传'
  return null
}

async function startParse(candidate: File): Promise<void> {
  if (parsing.value) return
  const current = runId
  parsing.value = true
  step.value = 0
  parseResult.value = null
  uploadResult.value = null
  uploadError.value = ''
  uploadProgress.value = 0
  try {
    const result = await parseUpload(candidate)
    if (current !== runId) return
    parseResult.value = result
    mapping.value = { keyword: '', value: '', date: '' }
    step.value = 1
  } catch (error) {
    if (current !== runId) return
    // 保持在第一步，保留所选文件以便「重新解析」重试
    toast.error(`文件解析失败：${getErrorMessage(error)}`)
  } finally {
    if (current === runId) parsing.value = false
  }
}

function handleFile(candidate: File | null | undefined): void {
  if (!candidate) return
  if (!selectedProjectId.value) {
    toast.warning('请先选择目标项目')
    return
  }
  const invalidMessage = validateFile(candidate)
  if (invalidMessage) {
    toast.error(invalidMessage)
    return
  }
  file.value = candidate
  void startParse(candidate)
}

function retryParse(): void {
  if (file.value) void startParse(file.value)
}

function openFilePicker(): void {
  if (!canSelectFile.value) return
  fileInputRef.value?.click()
}

function onFileInputChange(event: Event): void {
  const input = event.target as HTMLInputElement
  const candidate = input.files?.[0] ?? null
  // 清空 input，保证再次选择同一文件也能触发 change
  input.value = ''
  handleFile(candidate)
}

// 拖拽处理统一 preventDefault，避免浏览器直接打开被拖入的文件
function onDragEnter(event: DragEvent): void {
  event.preventDefault()
  if (!canSelectFile.value) return
  dragDepth++
  dragging.value = true
}

function onDragOver(event: DragEvent): void {
  event.preventDefault()
  if (!canSelectFile.value) return
  if (event.dataTransfer) event.dataTransfer.dropEffect = 'copy'
}

function onDragLeave(event: DragEvent): void {
  event.preventDefault()
  if (!canSelectFile.value) return
  dragDepth = Math.max(0, dragDepth - 1)
  if (dragDepth === 0) dragging.value = false
}

function onDrop(event: DragEvent): void {
  event.preventDefault()
  dragDepth = 0
  dragging.value = false
  if (!canSelectFile.value) return
  handleFile(event.dataTransfer?.files?.[0] ?? null)
}

function mappingIssue(): string | null {
  const values = mappingValues.value
  if (values.some((value) => !value)) return '请为关键词、数值和日期分别选择列'
  if (new Set(values).size !== 3) return '关键词、数值、日期不能使用同一列'
  return null
}

function handleTabChange(index: number): void {
  if (uploading.value) return
  if (index > maxStep.value) return
  step.value = index
}

function handleNextFromMapping(): void {
  const issue = mappingIssue()
  if (issue) {
    toast.error(issue)
    return
  }
  step.value = 2
}

function handleBack(): void {
  if (uploading.value) return
  // 返回映射页时清空上一次的导入结果，便于修改后重新导入
  if (step.value === 2) {
    uploadResult.value = null
    uploadError.value = ''
    uploadProgress.value = 0
  }
  if (step.value > 0) step.value -= 1
}

// 修改映射后清空上一次的导入结果，避免旧统计误导
watch(
  mapping,
  () => {
    if (!uploadResult.value) return
    uploadResult.value = null
    uploadError.value = ''
    uploadProgress.value = 0
  },
  { deep: true },
)

function handleClose(): void {
  if (uploading.value) return
  emit('close')
}

async function handleUpload(): Promise<void> {
  if (uploading.value) return

  const projectId = selectedProjectId.value
  const candidate = file.value
  if (!projectId) {
    toast.error('请先选择目标项目')
    step.value = 0
    return
  }
  if (!candidate) {
    toast.error('请先选择上传文件')
    step.value = 0
    return
  }
  const issue = mappingIssue()
  if (issue) {
    toast.error(issue)
    step.value = 1
    return
  }

  const current = runId
  uploading.value = true
  uploadProgress.value = 0
  uploadResult.value = null
  uploadError.value = ''
  try {
    const result = await uploadCustom(projectId, candidate, { ...mapping.value }, (percent) => {
      if (current === runId) {
        uploadProgress.value = Math.max(0, Math.min(100, Math.round(percent)))
      }
    })
    if (current !== runId) return
    uploadResult.value = result

    // 只要请求返回就通知父组件刷新统计/日志，失败时也不应丢失已写入的行
    emit('uploaded')

    if (result.invalidRows === 0 && result.skippedRows === 0) {
      toast.success(`成功导入 ${result.importedRows} 行数据`)
      emit('close')
    } else if (result.importedRows > 0) {
      toast.warning(
        `已导入 ${result.importedRows} 行，跳过 ${result.skippedRows} 行，无效 ${result.invalidRows} 行`,
      )
    } else if (result.skippedRows > 0 && result.invalidRows === 0) {
      // 全部为重复数据，没有新增行也没有无效行
      toast.warning(`没有新增数据，${result.skippedRows} 行与已有数据重复已跳过`)
    } else {
      toast.error(`导入失败：${result.invalidRows} 行数据无效，请检查列映射或文件内容`)
    }
  } catch (error) {
    if (current !== runId) return
    // 保持当前步骤可重试
    uploadError.value = getErrorMessage(error)
    toast.error(`导入失败：${uploadError.value}`)
  } finally {
    if (current === runId) uploading.value = false
  }
}
</script>

<template>
  <Teleport to="body">
    <TransitionRoot as="template" :show="open">
      <Dialog as="div" class="relative z-[1000]" @close="handleClose">
        <!-- 遮罩 -->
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
                class="relative w-full max-w-2xl rounded-2xl bg-[color:var(--color-surface-elevated)] shadow-overlay border border-[color:var(--color-border)] overflow-hidden max-h-[92vh] flex flex-col"
              >
                <!-- Header -->
                <div
                  class="flex items-start justify-between px-6 py-5 border-b border-[color:var(--color-border)]"
                >
                  <div class="flex items-start gap-3">
                    <div
                      class="w-10 h-10 rounded-lg bg-brand-gradient flex items-center justify-center flex-shrink-0"
                    >
                      <CloudArrowUpIcon class="w-5 h-5 text-white" />
                    </div>
                    <div>
                      <DialogTitle
                        as="h3"
                        class="text-base font-semibold text-neutral-900 dark:text-neutral-100"
                      >
                        上传自定义数据
                      </DialogTitle>
                      <p class="text-xs text-neutral-500 mt-0.5">
                        将 CSV / Excel / JSON 数据导入到你本人创建的项目
                      </p>
                    </div>
                  </div>
                  <button
                    :disabled="uploading"
                    class="p-1 rounded text-neutral-400 hover:text-neutral-700 dark:hover:text-neutral-200 hover:bg-neutral-100 dark:hover:bg-neutral-800 disabled:opacity-40"
                    aria-label="关闭"
                    @click="handleClose"
                  >
                    <XMarkIcon class="w-5 h-5" />
                  </button>
                </div>

                <TabGroup
                  :selected-index="step"
                  class="flex flex-col flex-1 min-h-0"
                  @change="handleTabChange"
                >
                  <!-- 步骤指示 -->
                  <TabList
                    class="flex items-center gap-1 px-6 pt-4 pb-2 overflow-x-auto border-b border-[color:var(--color-border)] focus:outline-none"
                  >
                    <Tab
                      v-for="(label, index) in STEPS"
                      :key="label"
                      :disabled="index > maxStep"
                      class="inline-flex items-center gap-1.5 rounded-md px-2.5 py-1.5 text-xs sm:text-sm font-medium transition-colors focus:outline-none disabled:cursor-not-allowed disabled:opacity-40"
                      :class="
                        index === step
                          ? 'bg-brand-50 text-brand-700 dark:bg-brand-500/12 dark:text-brand-300'
                          : 'text-neutral-500 dark:text-neutral-400 hover:bg-neutral-100 dark:hover:bg-neutral-800'
                      "
                    >
                      <span
                        :class="[
                          'w-5 h-5 rounded-full text-[11px] inline-flex items-center justify-center tabular-nums',
                          index === step
                            ? 'bg-brand-500 text-white'
                            : 'bg-neutral-200 dark:bg-neutral-700 text-neutral-600 dark:text-neutral-300',
                        ]"
                      >
                        {{ index + 1 }}
                      </span>
                      <span class="whitespace-nowrap">{{ label }}</span>
                      <ChevronRightIcon
                        v-if="index < STEPS.length - 1"
                        class="w-3.5 h-3.5 text-neutral-300 dark:text-neutral-600"
                      />
                    </Tab>
                  </TabList>

                  <TabPanels class="flex-1 overflow-y-auto min-h-0">
                    <!-- 步骤 1：选择项目与文件 -->
                    <TabPanel class="px-6 py-5 focus:outline-none">
                      <div class="space-y-4">
                        <div>
                          <label
                            for="custom-upload-project"
                            class="block text-[13px] font-medium text-neutral-700 dark:text-neutral-300 mb-1.5"
                          >
                            目标项目
                          </label>

                          <p v-if="projectsLoading" class="text-sm text-neutral-500">
                            正在加载项目…
                          </p>

                          <template v-else>
                            <select
                              id="custom-upload-project"
                              v-model.number="selectedProjectId"
                              :disabled="parsing || uploading"
                              class="w-full px-3.5 py-2.5 rounded-md border border-[color:var(--color-border)] bg-[color:var(--color-surface)] text-sm focus:outline-none focus:border-brand-500 focus:ring-2 focus:ring-brand-500/15 disabled:opacity-60"
                            >
                              <option :value="null" disabled>请选择项目</option>
                              <option
                                v-for="project in projects"
                                :key="project.id"
                                :value="project.id"
                              >
                                {{ project.name }}
                              </option>
                            </select>

                            <p
                              v-if="projectsError"
                              class="text-xs text-red-500 dark:text-red-400 mt-1.5"
                            >
                              项目加载失败：{{ projectsError }}
                              <button
                                type="button"
                                class="underline hover:no-underline"
                                @click="retryLoadProjects"
                              >
                                重试
                              </button>
                            </p>
                            <p
                              v-else-if="!projects.length"
                              class="text-xs text-amber-600 dark:text-amber-400 mt-1.5"
                            >
                              请先创建项目后再上传自定义数据。
                            </p>
                            <p v-else class="text-xs text-neutral-400 mt-1.5">
                              仅列出你本人创建的非归档项目（草稿与活跃项目）。
                            </p>
                          </template>
                        </div>

                        <!-- 拖拽上传区 -->
                        <div
                          role="button"
                          :tabindex="canSelectFile ? 0 : -1"
                          :aria-disabled="!canSelectFile"
                          :class="[
                            'rounded-xl border-2 border-dashed px-6 py-8 text-center transition-colors focus:outline-none',
                            canSelectFile ? 'cursor-pointer' : 'cursor-not-allowed opacity-60',
                            dragging
                              ? 'border-brand-500 bg-brand-50/60 dark:bg-brand-500/10'
                              : 'border-[color:var(--color-border)] hover:border-brand-300 dark:hover:border-brand-700',
                          ]"
                          @click="openFilePicker"
                          @keydown.enter.prevent="openFilePicker"
                          @keydown.space.prevent="openFilePicker"
                          @dragenter="onDragEnter"
                          @dragover="onDragOver"
                          @dragleave="onDragLeave"
                          @drop="onDrop"
                        >
                          <template v-if="parsing">
                            <svg
                              class="w-8 h-8 mx-auto animate-spin text-brand-500"
                              viewBox="0 0 24 24"
                              fill="none"
                            >
                              <circle
                                cx="12"
                                cy="12"
                                r="10"
                                stroke="currentColor"
                                stroke-width="3"
                                class="opacity-25"
                              ></circle>
                              <path
                                d="M4 12a8 8 0 018-8"
                                stroke="currentColor"
                                stroke-width="3"
                                stroke-linecap="round"
                              ></path>
                            </svg>
                            <p class="mt-3 text-sm text-neutral-600 dark:text-neutral-300">
                              正在解析 {{ file?.name }}…
                            </p>
                          </template>

                          <template v-else>
                            <CloudArrowUpIcon
                              :class="[
                                'w-10 h-10 mx-auto',
                                dragging ? 'text-brand-500' : 'text-neutral-400',
                              ]"
                            />
                            <p class="mt-3 text-sm text-neutral-600 dark:text-neutral-300">
                              将文件拖拽到此处，或
                              <span class="text-brand-600 dark:text-brand-400 font-medium">
                                点击选择
                              </span>
                            </p>
                            <p class="mt-1 text-xs text-neutral-400">
                              支持 CSV / Excel（.xlsx/.xls）/ JSON，单个文件不超过 10MB
                            </p>
                            <p
                              v-if="!projectsLoading && !projects.length"
                              class="mt-2 text-xs text-amber-600 dark:text-amber-400"
                            >
                              请先创建项目后再上传。
                            </p>
                          </template>
                        </div>

                        <input
                          ref="fileInputRef"
                          type="file"
                          class="hidden"
                          accept=".csv,.xlsx,.xls,.json"
                          :disabled="!canSelectFile"
                          @change="onFileInputChange"
                        />

                        <!-- 已选文件 -->
                        <div
                          v-if="file && !parsing"
                          class="flex flex-col sm:flex-row sm:items-center justify-between gap-3 rounded-lg border border-[color:var(--color-border)] bg-[color:var(--color-surface-muted)]/50 px-3.5 py-3"
                        >
                          <div class="flex items-center gap-2.5 min-w-0">
                            <DocumentTextIcon class="w-5 h-5 text-brand-500 flex-shrink-0" />
                            <div class="min-w-0">
                              <p
                                class="text-sm text-neutral-700 dark:text-neutral-200 truncate"
                                :title="file.name"
                              >
                                {{ file.name }}
                              </p>
                              <p class="text-xs text-neutral-400">{{ formatSize(file.size) }}</p>
                            </div>
                          </div>
                          <div class="flex flex-wrap items-center gap-2 flex-shrink-0">
                            <AppButton
                              v-if="!parseResult"
                              size="sm"
                              variant="secondary"
                              :disabled="!canSelectFile"
                              @click="retryParse"
                            >
                              重新解析
                            </AppButton>
                            <AppButton
                              size="sm"
                              variant="ghost"
                              :disabled="!canSelectFile"
                              @click="openFilePicker"
                            >
                              重新选择
                            </AppButton>
                          </div>
                        </div>

                        <p
                          v-if="file && !parseResult && !parsing"
                          class="text-xs text-red-500 dark:text-red-400"
                        >
                          文件解析未成功，可点击「重新解析」重试。
                        </p>
                      </div>
                    </TabPanel>

                    <!-- 步骤 2：配置列映射 -->
                    <TabPanel class="px-6 py-5 focus:outline-none">
                      <div class="space-y-5">
                        <div
                          class="rounded-lg border border-[color:var(--color-border)] bg-[color:var(--color-surface-muted)]/50 px-3.5 py-3"
                        >
                          <p class="text-sm text-neutral-700 dark:text-neutral-200 break-all">
                            {{ file?.name }}
                          </p>
                          <p class="text-xs text-neutral-500 mt-1">
                            共 {{ totalRows }} 行数据，请选择三列分别作为关键词、数值与日期。
                          </p>
                        </div>

                        <div>
                          <p class="text-[13px] font-medium text-neutral-700 dark:text-neutral-300">
                            文件列
                          </p>
                          <div class="flex flex-wrap gap-1.5 mt-2">
                            <AppBadge
                              v-for="column in parseResult?.columns ?? []"
                              :key="column"
                              tone="neutral"
                            >
                              {{ column }}
                            </AppBadge>
                            <span
                              v-if="!parseResult?.columns?.length"
                              class="text-xs text-neutral-400"
                            >
                              未识别到列名
                            </span>
                          </div>
                        </div>

                        <div class="space-y-4">
                          <div v-for="field in MAPPING_FIELDS" :key="field.key">
                            <label
                              :for="`custom-upload-${field.key}`"
                              class="block text-[13px] font-medium text-neutral-700 dark:text-neutral-300 mb-1.5"
                            >
                              {{ field.label }}
                            </label>
                            <select
                              :id="`custom-upload-${field.key}`"
                              v-model="mapping[field.key]"
                              class="w-full px-3.5 py-2.5 rounded-md border border-[color:var(--color-border)] bg-[color:var(--color-surface)] text-sm focus:outline-none focus:border-brand-500 focus:ring-2 focus:ring-brand-500/15"
                            >
                              <option value="" disabled>请选择列</option>
                              <option
                                v-for="column in parseResult?.columns ?? []"
                                :key="column"
                                :value="column"
                              >
                                {{ column }}
                              </option>
                            </select>
                            <p class="text-xs text-neutral-400 mt-1.5">{{ field.hint }}</p>
                          </div>
                        </div>

                        <p
                          v-if="!mappingValid"
                          class="text-xs text-amber-600 dark:text-amber-400 leading-relaxed"
                        >
                          请为关键词、数值、日期选择三个互不相同的列后继续。
                        </p>
                      </div>
                    </TabPanel>

                    <!-- 步骤 3：预览并导入 -->
                    <TabPanel class="px-6 py-5 focus:outline-none">
                      <div class="space-y-4">
                        <div
                          class="rounded-lg border border-[color:var(--color-border)] bg-[color:var(--color-surface-muted)]/50 px-3.5 py-3"
                        >
                          <p class="text-sm text-neutral-700 dark:text-neutral-200">
                            即将向项目「{{ selectedProject?.name ?? '—' }}」导入
                            <span class="font-semibold tabular-nums">{{ totalRows }}</span> 行数据
                          </p>
                          <p class="text-xs text-neutral-500 mt-1 break-all">{{ file?.name }}</p>
                        </div>

                        <div
                          class="overflow-x-auto rounded-lg border border-[color:var(--color-border)]"
                        >
                          <table class="min-w-full text-sm">
                            <thead
                              class="bg-[color:var(--color-surface-muted)]/70 text-neutral-500 dark:text-neutral-400"
                            >
                              <tr>
                                <th class="px-3 py-2 text-left text-xs font-medium w-10">#</th>
                                <th class="px-3 py-2 text-left text-xs font-medium">
                                  关键词
                                  <span class="font-normal text-neutral-400">
                                    （{{ mapping.keyword }}）
                                  </span>
                                </th>
                                <th class="px-3 py-2 text-left text-xs font-medium">
                                  数值
                                  <span class="font-normal text-neutral-400">
                                    （{{ mapping.value }}）
                                  </span>
                                </th>
                                <th class="px-3 py-2 text-left text-xs font-medium">
                                  日期
                                  <span class="font-normal text-neutral-400">
                                    （{{ mapping.date }}）
                                  </span>
                                </th>
                              </tr>
                            </thead>
                            <tbody>
                              <tr
                                v-for="(row, index) in previewRows"
                                :key="index"
                                class="border-t border-[color:var(--color-border)]"
                              >
                                <td class="px-3 py-2 text-xs text-neutral-400 tabular-nums">
                                  {{ index + 1 }}
                                </td>
                                <td
                                  class="px-3 py-2 text-neutral-700 dark:text-neutral-200 max-w-[12rem] truncate"
                                  :title="row[mapping.keyword]"
                                >
                                  {{ row[mapping.keyword] || '—' }}
                                </td>
                                <td
                                  class="px-3 py-2 text-neutral-700 dark:text-neutral-200 tabular-nums"
                                >
                                  {{ row[mapping.value] || '—' }}
                                </td>
                                <td class="px-3 py-2 text-neutral-700 dark:text-neutral-200">
                                  {{ row[mapping.date] || '—' }}
                                </td>
                              </tr>
                            </tbody>
                          </table>
                        </div>
                        <p v-if="!previewRows.length" class="text-xs text-neutral-400">
                          文件没有可预览的数据行。
                        </p>
                        <p v-else class="text-xs text-neutral-400">
                          仅展示前 {{ PREVIEW_LIMIT }} 行，实际以文件全部数据为准。
                        </p>

                        <!-- 上传进度 -->
                        <div v-if="uploading" class="space-y-1.5">
                          <div class="flex items-center justify-between text-xs text-neutral-500">
                            <span>
                              {{ uploadProgress >= 100 ? '服务器处理中…' : '正在上传…' }}
                            </span>
                            <span class="tabular-nums">{{ uploadProgress }}%</span>
                          </div>
                          <div
                            class="h-2 rounded-full bg-neutral-200 dark:bg-neutral-700 overflow-hidden"
                          >
                            <div
                              class="h-full bg-brand-500 transition-all duration-150"
                              :style="{ width: `${uploadProgress}%` }"
                            ></div>
                          </div>
                        </div>

                        <!-- 后端导入统计 -->
                        <div v-if="uploadResult" class="space-y-3">
                          <div class="grid grid-cols-2 sm:grid-cols-4 gap-2">
                            <div
                              class="rounded-lg border border-[color:var(--color-border)] px-3 py-2"
                            >
                              <p class="text-[11px] text-neutral-400">总行数</p>
                              <p class="text-lg font-semibold tabular-nums">
                                {{ uploadResult.totalRows }}
                              </p>
                            </div>
                            <div
                              class="rounded-lg border border-[color:var(--color-border)] px-3 py-2"
                            >
                              <p class="text-[11px] text-neutral-400">成功导入</p>
                              <p
                                class="text-lg font-semibold tabular-nums text-emerald-600 dark:text-emerald-400"
                              >
                                {{ uploadResult.importedRows }}
                              </p>
                            </div>
                            <div
                              class="rounded-lg border border-[color:var(--color-border)] px-3 py-2"
                            >
                              <p class="text-[11px] text-neutral-400">重复跳过</p>
                              <p
                                class="text-lg font-semibold tabular-nums text-amber-600 dark:text-amber-400"
                              >
                                {{ uploadResult.skippedRows }}
                              </p>
                            </div>
                            <div
                              class="rounded-lg border border-[color:var(--color-border)] px-3 py-2"
                            >
                              <p class="text-[11px] text-neutral-400">无效行</p>
                              <p
                                class="text-lg font-semibold tabular-nums text-red-600 dark:text-red-400"
                              >
                                {{ uploadResult.invalidRows }}
                              </p>
                            </div>
                          </div>

                          <div
                            v-if="uploadResult.errors.length"
                            class="rounded-lg border border-red-200 dark:border-red-900/60 bg-red-50/60 dark:bg-red-950/20 px-3.5 py-3"
                          >
                            <div class="flex items-center gap-2">
                              <ExclamationCircleIcon class="w-4 h-4 text-red-500 flex-shrink-0" />
                              <p class="text-xs font-medium text-red-700 dark:text-red-300">
                                错误明细（{{ uploadResult.errors.length }} 条）
                              </p>
                            </div>
                            <ul
                              class="mt-2 max-h-40 overflow-y-auto space-y-1 text-xs text-red-600 dark:text-red-300"
                            >
                              <li
                                v-for="error in uploadResult.errors"
                                :key="`${error.row}-${error.message}`"
                                class="break-all"
                              >
                                第 {{ error.row }} 行：{{ error.message }}
                              </li>
                            </ul>
                          </div>
                        </div>

                        <p v-if="uploadError" class="text-sm text-red-500 dark:text-red-400">
                          {{ uploadError }}
                        </p>
                      </div>
                    </TabPanel>
                  </TabPanels>

                  <!-- Footer -->
                  <div
                    class="flex flex-col-reverse sm:flex-row sm:items-center sm:justify-between gap-2 px-6 py-4 border-t border-[color:var(--color-border)] bg-[color:var(--color-surface-muted)]/40"
                  >
                    <AppButton
                      v-if="step > 0 && !uploading && !uploadResult"
                      variant="ghost"
                      @click="handleBack"
                    >
                      <ChevronLeftIcon class="w-4 h-4" />
                      上一步
                    </AppButton>
                    <span v-else></span>

                    <div class="flex flex-wrap justify-end gap-2">
                      <AppButton variant="ghost" :disabled="uploading" @click="handleClose">
                        {{ uploadResult ? '完成' : '取消' }}
                      </AppButton>

                      <AppButton
                        v-if="step === 1"
                        variant="primary"
                        :disabled="!mappingValid"
                        @click="handleNextFromMapping"
                      >
                        下一步
                        <ChevronRightIcon class="w-4 h-4" />
                      </AppButton>

                      <AppButton
                        v-else-if="step === 2 && !uploadResult"
                        variant="primary"
                        :loading="uploading"
                        :disabled="!canSelectFile"
                        @click="handleUpload"
                      >
                        {{
                          uploading ? (uploadProgress >= 100 ? '处理中…' : '上传中…') : '确认导入'
                        }}
                      </AppButton>

                      <AppButton
                        v-else-if="step === 2 && uploadResult && uploadResult.importedRows === 0"
                        variant="secondary"
                        :disabled="uploading"
                        @click="handleUpload"
                      >
                        重试导入
                      </AppButton>
                    </div>
                  </div>
                </TabGroup>
              </DialogPanel>
            </TransitionChild>
          </div>
        </div>
      </Dialog>
    </TransitionRoot>
  </Teleport>
</template>
