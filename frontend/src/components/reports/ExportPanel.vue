<script setup lang="ts">
import { computed, onBeforeUnmount, reactive, ref, watch } from 'vue'
import AppButton from '@/components/ui/AppButton.vue'
import { useReportExport } from '@/composables/useReportExport'
import type {
  CoverConfig,
  ExportFormat,
  ExportOptions,
  ExportTask,
  ReportSettings,
} from '@/types/report'
import { toast } from '@/utils/feedback'

const props = withDefaults(
  defineProps<{
    coverConfig: CoverConfig
    settings: ReportSettings
    reportId: number
    /** 导出前保存报告，返回 false 时中止导出 */
    beforeExport: () => Promise<boolean>
    /** 是否展示分享入口（查看者只读时隐藏） */
    canShare?: boolean
    /** 只读模式下隐藏会修改报告内容的品牌与定时配置 */
    readonly?: boolean
  }>(),
  {
    coverConfig: () => ({}),
    settings: () => ({}),
    canShare: true,
    readonly: false,
  },
)

const emit = defineEmits<{
  'update:coverConfig': [patch: Partial<CoverConfig>]
  'update:settings': [patch: Partial<ReportSettings>]
  share: []
}>()

type ContentSetting = 'showDataSources' | 'showCharts' | 'showLogo'

const FORMAT_OPTIONS: Array<{ key: ExportFormat; label: string }> = [
  { key: 'pdf', label: 'PDF' },
  { key: 'ppt', label: 'PPT' },
  { key: 'excel', label: 'Excel' },
]

const CONTENT_OPTIONS: Array<{ key: ContentSetting; label: string }> = [
  { key: 'showDataSources', label: '数据来源注释' },
  { key: 'showCharts', label: '图表交互' },
  { key: 'showLogo', label: '品牌标识' },
]

/** 可多选导出格式，点击导出时逐个创建任务 */
const formats = reactive<Record<ExportFormat, boolean>>({
  pdf: true,
  ppt: false,
  excel: false,
})

/** 原始数据附录作为本次导出选项，不写入报告设置 */
const includeRawAppendix = ref(false)

const reportIdRef = computed(() => props.reportId)
const { tasks, active, start } = useReportExport(reportIdRef)
/** 创建任务期间禁用导出按钮，避免重复提交 */
const starting = ref(false)

const selectedFormats = computed<ExportFormat[]>(() =>
  FORMAT_OPTIONS.filter((option) => formats[option.key]).map((option) => option.key),
)

const FORMAT_LABELS: Record<ExportFormat, string> = {
  pdf: 'PDF',
  ppt: 'PPT',
  excel: 'Excel',
}

const STATUS_LABELS: Record<ExportTask['status'], string> = {
  pending: '排队中',
  running: '生成中',
  completed: '已完成',
  failed: '失败',
}

function buildOptions(): ExportOptions {
  return {
    showDataSources: isSettingEnabled('showDataSources'),
    showCharts: isSettingEnabled('showCharts'),
    showLogo: isSettingEnabled('showLogo'),
    includeRawAppendix: includeRawAppendix.value,
  }
}

async function handleExport(): Promise<void> {
  if (starting.value) return
  if (!selectedFormats.value.length) {
    toast.warning('请至少选择一种导出格式')
    return
  }
  starting.value = true
  try {
    // 先保存，保存失败或仍有未保存内容时中止，避免导出旧快照
    if (!(await props.beforeExport())) return
    const options = buildOptions()
    for (const format of selectedFormats.value) {
      await start(format, options)
    }
    toast.success('导出任务已创建，完成后将自动下载')
  } catch (e: unknown) {
    toast.error(e instanceof Error ? e.message : '导出任务创建失败')
  } finally {
    starting.value = false
  }
}

function taskProgress(task: ExportTask): number {
  if (task.status === 'completed') return 100
  return Math.max(0, Math.min(task.progress ?? 0, 100))
}

function statusClass(status: ExportTask['status']): string {
  if (status === 'completed') return 'text-emerald-500'
  if (status === 'failed') return 'text-red-500'
  return 'text-neutral-400'
}

const scheduleEnabled = ref(false)
const cron = ref('')

const brandColor = computed(() => props.coverConfig.brandColor ?? '#315F92')

/** Logo URL 受控输入：与 coverConfig 双向同步，同时限制 500 字符 */
const logoUrl = ref('')
watch(
  () => props.coverConfig.brandLogo,
  (value) => {
    const next = value ?? ''
    if (logoUrl.value !== next) logoUrl.value = next
  },
  { immediate: true },
)

/** 本地上传只生成 object URL 预览，不持久化 */
const localPreview = ref('')
const logoFileInput = ref<HTMLInputElement | null>(null)

function isSettingEnabled(key: ContentSetting): boolean {
  return props.settings[key] !== false
}

function onContentChange(key: ContentSetting, event: Event): void {
  // 只读（viewer）模式不写入报告设置，避免触发后端 8004
  if (props.readonly) return
  emit('update:settings', { [key]: (event.target as HTMLInputElement).checked })
}

function onBrandColorInput(event: Event): void {
  const value = (event.target as HTMLInputElement).value
  emit('update:coverConfig', { brandColor: value })
}

function onLogoUrlInput(event: Event): void {
  const value = (event.target as HTMLInputElement).value.slice(0, 500)
  logoUrl.value = value
  emit('update:coverConfig', { brandLogo: value })
}

function openLogoPicker(): void {
  logoFileInput.value?.click()
}

function revokeLocalPreview(): void {
  if (!localPreview.value) return
  URL.revokeObjectURL(localPreview.value)
  localPreview.value = ''
}

function onLogoFileChange(event: Event): void {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0] ?? null
  // 清空 input，保证再次选择同一文件也能触发 change
  input.value = ''
  if (!file) return
  if (!file.type.startsWith('image/')) {
    toast.error('请选择图片文件')
    return
  }
  revokeLocalPreview()
  localPreview.value = URL.createObjectURL(file)
  toast.info('上传图片仅预览，持久化请填写 URL')
}

function onScheduleToggle(event: Event): void {
  scheduleEnabled.value = (event.target as HTMLInputElement).checked
  toast.info('定时生成将在后续版本接入')
}

onBeforeUnmount(revokeLocalPreview)
</script>

<template>
  <aside
    class="flex h-full w-[170px] flex-shrink-0 flex-col border-l border-neutral-200 bg-white text-xs dark:border-neutral-800 dark:bg-[color:var(--color-surface)]"
    aria-label="导出设置"
  >
    <div class="flex-1 space-y-4 overflow-y-auto p-3">
      <!-- 导出格式 -->
      <section>
        <h3 class="mb-2 text-[11px] font-semibold text-neutral-500 dark:text-neutral-400">
          导出格式
        </h3>
        <div class="space-y-1.5">
          <label
            v-for="option in FORMAT_OPTIONS"
            :key="option.key"
            class="flex cursor-pointer items-center gap-1.5 text-neutral-600 dark:text-neutral-300"
          >
            <input
              v-model="formats[option.key]"
              type="checkbox"
              class="h-3.5 w-3.5 accent-brand-500"
            >
            <span>{{ option.label }}</span>
          </label>
        </div>
      </section>

      <!-- 导出任务进度 -->
      <section v-if="tasks.length">
        <h3 class="mb-2 text-[11px] font-semibold text-neutral-500 dark:text-neutral-400">
          导出任务
        </h3>
        <ul class="space-y-2">
          <li
            v-for="task in tasks"
            :key="task.taskId"
            class="space-y-1"
          >
            <div class="flex items-center justify-between gap-2">
              <span class="truncate font-medium text-neutral-600 dark:text-neutral-300">
                {{ FORMAT_LABELS[task.format] }}
              </span>
              <span
                class="flex-shrink-0 text-[10px]"
                :class="statusClass(task.status)"
              >
                {{ STATUS_LABELS[task.status] }}
              </span>
            </div>
            <div
              v-if="task.status === 'pending' || task.status === 'running'"
              class="h-1 overflow-hidden rounded-full bg-neutral-200 dark:bg-neutral-700"
            >
              <div
                class="h-full rounded-full bg-brand-500 transition-all"
                :style="{ width: `${taskProgress(task)}%` }"
              />
            </div>
            <p
              v-if="task.status === 'failed' && task.error"
              class="line-clamp-2 text-[10px] leading-relaxed text-red-500"
              :title="task.error"
            >
              {{ task.error }}
            </p>
            <div
              v-else-if="task.status === 'completed'"
              class="flex items-center gap-2"
            >
              <span
                class="min-w-0 flex-1 truncate text-[10px] text-neutral-400"
                :title="task.fileName"
              >
                {{ task.fileName || '导出完成' }}
              </span>
              <a
                v-if="task.downloadUrl"
                :href="task.downloadUrl"
                :download="task.fileName"
                target="_blank"
                rel="noopener"
                class="flex-shrink-0 text-[10px] font-medium text-brand-500 hover:text-brand-600 dark:text-brand-400 dark:hover:text-brand-300"
              >
                下载
              </a>
            </div>
          </li>
        </ul>
      </section>

      <!-- 内容选项 -->
      <section>
        <h3 class="mb-2 text-[11px] font-semibold text-neutral-500 dark:text-neutral-400">
          内容选项
        </h3>
        <div class="space-y-1.5">
          <label
            v-for="option in CONTENT_OPTIONS"
            :key="option.key"
            :class="[
              'flex items-center gap-1.5 text-neutral-600 dark:text-neutral-300',
              readonly ? 'cursor-not-allowed opacity-60' : 'cursor-pointer',
            ]"
          >
            <input
              type="checkbox"
              class="h-3.5 w-3.5 accent-brand-500"
              :checked="isSettingEnabled(option.key)"
              :disabled="readonly"
              @change="onContentChange(option.key, $event)"
            >
            <span>{{ option.label }}</span>
          </label>
          <label
            class="flex cursor-pointer items-center gap-1.5 text-neutral-600 dark:text-neutral-300"
          >
            <input
              v-model="includeRawAppendix"
              type="checkbox"
              class="h-3.5 w-3.5 accent-brand-500"
            >
            <span>原始数据附录</span>
          </label>
        </div>
      </section>

      <!-- 品牌定制：只读模式隐藏，避免查看者修改报告封面配置 -->
      <section v-if="!readonly">
        <h3 class="mb-2 text-[11px] font-semibold text-neutral-500 dark:text-neutral-400">
          品牌定制
        </h3>
        <div class="space-y-2">
          <div class="flex items-center justify-between gap-2">
            <span class="text-neutral-600 dark:text-neutral-300">品牌色</span>
            <input
              type="color"
              :value="brandColor"
              class="h-7 w-9 cursor-pointer rounded border border-neutral-200 bg-white p-0.5 dark:border-neutral-700 dark:bg-neutral-800"
              aria-label="品牌色"
              @input="onBrandColorInput"
            >
          </div>

          <div>
            <label
              class="mb-1 block text-[11px] text-neutral-600 dark:text-neutral-300"
              for="export-logo-url"
            >
              Logo 图片 URL
            </label>
            <input
              id="export-logo-url"
              type="text"
              :value="logoUrl"
              maxlength="500"
              placeholder="https://example.com/logo.png"
              class="w-full rounded-md border border-neutral-200 bg-white px-2 py-1.5 text-[11px] text-neutral-700 placeholder:text-neutral-400 focus:border-brand-400 focus:outline-none focus:ring-2 focus:ring-brand-500/15 dark:border-neutral-700 dark:bg-neutral-800 dark:text-neutral-200"
              @input="onLogoUrlInput"
            >
            <p class="mt-1 text-[10px] leading-relaxed text-neutral-400">
              最多 500 字符。
            </p>
          </div>

          <div class="flex items-center gap-2">
            <img
              v-if="localPreview || logoUrl"
              :src="localPreview || logoUrl"
              alt="Logo 预览"
              class="h-9 w-9 flex-shrink-0 rounded border border-neutral-200 bg-white object-contain p-0.5 dark:border-neutral-700 dark:bg-neutral-800"
            >
            <AppButton
              size="sm"
              variant="secondary"
              @click="openLogoPicker"
            >
              上传预览
            </AppButton>
            <input
              ref="logoFileInput"
              type="file"
              accept="image/*"
              class="hidden"
              @change="onLogoFileChange"
            >
          </div>
          <p class="text-[10px] leading-relaxed text-neutral-400">
            上传图片仅预览，持久化请填写 URL。
          </p>
        </div>
      </section>

      <!-- 定时生成：占位，只读模式隐藏 -->
      <section v-if="!readonly">
        <h3 class="mb-2 text-[11px] font-semibold text-neutral-500 dark:text-neutral-400">
          定时生成
        </h3>
        <label class="flex cursor-pointer items-center gap-1.5 text-neutral-600 dark:text-neutral-300">
          <input
            type="checkbox"
            class="h-3.5 w-3.5 accent-brand-500"
            :checked="scheduleEnabled"
            @change="onScheduleToggle"
          >
          <span>启用定时生成</span>
        </label>
        <input
          v-if="scheduleEnabled"
          v-model="cron"
          type="text"
          placeholder="0 9 * * 1"
          class="mt-2 w-full rounded-md border border-neutral-200 bg-white px-2 py-1.5 text-[11px] text-neutral-700 placeholder:text-neutral-400 focus:border-brand-400 focus:outline-none focus:ring-2 focus:ring-brand-500/15 dark:border-neutral-700 dark:bg-neutral-800 dark:text-neutral-200"
        >
        <p class="mt-1 text-[10px] leading-relaxed text-neutral-400">
          占位功能，暂不保存。
        </p>
      </section>
    </div>

    <!-- 底部操作 -->
    <div class="space-y-2 border-t border-neutral-200 p-3 dark:border-neutral-800">
      <p
        v-if="active.length"
        class="text-center text-[10px] text-neutral-400"
      >
        正在生成 {{ active.length }} 个导出文件…
      </p>
      <AppButton
        block
        size="sm"
        variant="primary"
        :loading="starting"
        :disabled="starting"
        @click="handleExport"
      >
        {{ starting ? '导出中…' : '开始导出' }}
      </AppButton>
      <AppButton
        v-if="canShare"
        block
        size="sm"
        variant="secondary"
        @click="emit('share')"
      >
        分享链接
      </AppButton>
    </div>
  </aside>
</template>
