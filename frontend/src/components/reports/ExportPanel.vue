<script setup lang="ts">
import { computed, onBeforeUnmount, reactive, ref, watch } from 'vue'
import AppButton from '@/components/ui/AppButton.vue'
import type { CoverConfig, ReportSettings } from '@/types/report'
import { toast } from '@/utils/feedback'

const props = withDefaults(
  defineProps<{
    coverConfig: CoverConfig
    settings: ReportSettings
  }>(),
  {
    coverConfig: () => ({}),
    settings: () => ({}),
  },
)

const emit = defineEmits<{
  'update:coverConfig': [patch: Partial<CoverConfig>]
  'update:settings': [patch: Partial<ReportSettings>]
  export: []
  share: []
}>()

type ExportFormat = 'pdf' | 'ppt' | 'excel' | 'link'
type ContentSetting = 'showDataSources' | 'showCharts' | 'showLogo'

const FORMAT_OPTIONS: Array<{ key: ExportFormat; label: string }> = [
  { key: 'pdf', label: 'PDF' },
  { key: 'ppt', label: 'PPT' },
  { key: 'excel', label: 'Excel' },
  { key: 'link', label: '在线链接' },
]

const CONTENT_OPTIONS: Array<{ key: ContentSetting; label: string }> = [
  { key: 'showDataSources', label: '数据来源注释' },
  { key: 'showCharts', label: '图表交互' },
  { key: 'showLogo', label: '品牌标识' },
]

/** 导出格式仅为本地状态，本阶段不发起导出请求 */
const formats = reactive<Record<ExportFormat, boolean>>({
  pdf: true,
  ppt: false,
  excel: false,
  link: false,
})

/** 原始数据附录仅作本地占位，不写入报告设置 */
const includeRawAppendix = ref(false)

const scheduleEnabled = ref(false)
const cron = ref('')

const brandColor = computed(() => props.coverConfig.brandColor ?? '#6366F1')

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

      <!-- 内容选项 -->
      <section>
        <h3 class="mb-2 text-[11px] font-semibold text-neutral-500 dark:text-neutral-400">
          内容选项
        </h3>
        <div class="space-y-1.5">
          <label
            v-for="option in CONTENT_OPTIONS"
            :key="option.key"
            class="flex cursor-pointer items-center gap-1.5 text-neutral-600 dark:text-neutral-300"
          >
            <input
              type="checkbox"
              class="h-3.5 w-3.5 accent-brand-500"
              :checked="isSettingEnabled(option.key)"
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

      <!-- 品牌定制 -->
      <section>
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

      <!-- 定时生成：占位 -->
      <section>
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
      <AppButton
        block
        size="sm"
        variant="primary"
        @click="emit('export')"
      >
        导出 PDF
      </AppButton>
      <AppButton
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
