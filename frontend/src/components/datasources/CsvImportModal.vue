<script setup lang="ts">
import { ref } from 'vue'
import type { Project } from '@/types/project'
import type { CsvImportResult } from '@/types/datasource'
import { datasourceApi } from '@/api/datasource'
import AppButton from '@/components/ui/AppButton.vue'
import { toast } from '@/utils/feedback'
import {
  XMarkIcon,
  ArrowUpTrayIcon,
  DocumentArrowDownIcon,
  CheckCircleIcon,
  ExclamationTriangleIcon,
} from '@heroicons/vue/24/outline'

const props = defineProps<{
  projects: Project[]
  defaultProjectId?: number
}>()

const emit = defineEmits<{
  (e: 'close'): void
  (e: 'imported', res: CsvImportResult): void
}>()

const selectedProjectId = ref<number | undefined>(props.defaultProjectId || props.projects[0]?.id)
const file = ref<File | null>(null)
const dragging = ref(false)
const uploading = ref(false)
const importResult = ref<CsvImportResult | null>(null)

function onFileSelected(e: Event) {
  const input = e.target as HTMLInputElement
  if (input.files?.[0]) {
    file.value = input.files[0]
    importResult.value = null
  }
}

function onDrop(e: DragEvent) {
  dragging.value = false
  const f = e.dataTransfer?.files?.[0]
  if (f) {
    file.value = f
    importResult.value = null
  }
}

async function handleDownloadTemplate() {
  try {
    await datasourceApi.downloadTemplate()
    toast.success('CSV 模板已下载')
  } catch (e: unknown) {
    toast.error(e instanceof Error ? e.message : '模板下载失败')
  }
}

async function handleUpload() {
  if (!selectedProjectId.value) {
    toast.warning('请先选择目标项目')
    return
  }
  if (!file.value) {
    toast.warning('请选择 CSV 文件')
    return
  }
  uploading.value = true
  try {
    const res = await datasourceApi.importCsv(selectedProjectId.value, file.value)
    importResult.value = res
    toast.success(`成功导入 ${res.importedCount} 条趋势数据`)
    emit('imported', res)
  } catch (e: unknown) {
    toast.error(e instanceof Error ? e.message : 'CSV 导入失败')
  } finally {
    uploading.value = false
  }
}
</script>

<template>
  <div class="fixed inset-0 z-50 flex items-center justify-center p-4 bg-black/50 backdrop-blur-xs animate-fade-in">
    <div class="w-full max-w-lg rounded-2xl bg-[color:var(--color-surface-elevated)] border border-[color:var(--color-border)] shadow-overlay overflow-hidden animate-slide-up">
      <div class="flex items-center justify-between px-6 py-4 border-b border-[color:var(--color-border)]">
        <div class="flex items-center gap-2.5">
          <div class="w-8 h-8 rounded-lg bg-emerald-50 dark:bg-emerald-500/15 flex items-center justify-center text-emerald-600 dark:text-emerald-400">
            <ArrowUpTrayIcon class="w-4 h-4" />
          </div>
          <div>
            <h3 class="text-base font-semibold text-neutral-900 dark:text-neutral-100">导入自定义 CSV 趋势数据</h3>
            <p class="text-xs text-neutral-500 dark:text-neutral-400">支持 UTF-8 CSV，直接写入目标项目趋势表</p>
          </div>
        </div>
        <button
          type="button"
          class="p-1.5 rounded-md text-neutral-400 hover:text-neutral-600 dark:hover:text-neutral-200 hover:bg-neutral-100 dark:hover:bg-neutral-800"
          @click="emit('close')"
        >
          <XMarkIcon class="w-5 h-5" />
        </button>
      </div>

      <div class="px-6 py-5 space-y-4">
        <div>
          <div class="flex items-center justify-between mb-1.5">
            <label class="text-xs font-medium text-neutral-700 dark:text-neutral-300">目标项目</label>
            <button
              type="button"
              class="inline-flex items-center gap-1 text-xs text-brand-600 dark:text-brand-400 hover:underline"
              @click="handleDownloadTemplate"
            >
              <DocumentArrowDownIcon class="w-3.5 h-3.5" />下载标准模板
            </button>
          </div>
          <select v-model="selectedProjectId" class="ds-input py-2">
            <option v-if="!projects.length" disabled :value="undefined">暂无项目，请先创建项目</option>
            <option v-for="p in projects" :key="p.id" :value="p.id">
              {{ p.name }} ({{ p.industry }})
            </option>
          </select>
        </div>

        <!-- 拖拽上传区 -->
        <label
          :class="[
            'block rounded-xl border-2 border-dashed p-6 text-center cursor-pointer transition-colors',
            dragging
              ? 'border-brand-500 bg-brand-50/60 dark:bg-brand-500/10'
              : 'border-[color:var(--color-border-strong)] hover:border-brand-400 bg-[color:var(--color-surface-muted)]/40',
          ]"
          @dragover.prevent="dragging = true"
          @dragleave.prevent="dragging = false"
          @drop.prevent="onDrop"
        >
          <input type="file" accept=".csv,text/csv" class="hidden" @change="onFileSelected" />
          <ArrowUpTrayIcon class="w-7 h-7 mx-auto text-neutral-400 mb-2" />
          <p v-if="file" class="text-sm font-medium text-neutral-900 dark:text-neutral-100">
            {{ file.name }}
            <span class="text-xs text-neutral-400 ml-1">({{ (file.size / 1024).toFixed(1) }} KB)</span>
          </p>
          <template v-else>
            <p class="text-sm font-medium text-neutral-700 dark:text-neutral-200">点击选择或拖拽 CSV 文件到此处</p>
            <p class="text-xs text-neutral-400 mt-1">必需列: keyword, value, data_date · 可选: metric_type, confidence</p>
          </template>
        </label>

        <!-- 导入结果 -->
        <div
          v-if="importResult"
          class="rounded-xl border border-emerald-200 dark:border-emerald-700/40 bg-emerald-50/70 dark:bg-emerald-500/10 p-3.5 text-xs space-y-2"
        >
          <div class="flex items-center gap-2 text-emerald-800 dark:text-emerald-200 font-medium">
            <CheckCircleIcon class="w-4 h-4 flex-shrink-0" />
            <span>写入 {{ importResult.importedCount }} 条，跳过 {{ importResult.skippedCount }} 条</span>
          </div>
          <div v-if="importResult.warnings.length" class="space-y-1 text-amber-700 dark:text-amber-300">
            <div v-for="(w, i) in importResult.warnings.slice(0, 5)" :key="i" class="flex items-start gap-1">
              <ExclamationTriangleIcon class="w-3.5 h-3.5 mt-0.5 flex-shrink-0" />
              <span>{{ w }}</span>
            </div>
          </div>
        </div>

        <div class="flex items-center justify-end gap-2 pt-2 border-t border-[color:var(--color-border)]">
          <AppButton variant="secondary" @click="emit('close')">关闭</AppButton>
          <AppButton :loading="uploading" :disabled="!file || !selectedProjectId" @click="handleUpload">
            开始导入
          </AppButton>
        </div>
      </div>
    </div>
  </div>
</template>
