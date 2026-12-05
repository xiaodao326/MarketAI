<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { onBeforeRouteLeave, useRoute, useRouter } from 'vue-router'
import { useMediaQuery } from '@vueuse/core'
import {
  ArrowLeftIcon,
  ArrowUturnLeftIcon,
  ArrowUturnRightIcon,
  ClockIcon,
  ExclamationCircleIcon,
  EyeIcon,
  SparklesIcon,
  Squares2X2Icon,
  XMarkIcon,
} from '@heroicons/vue/24/outline'
import AppButton from '@/components/ui/AppButton.vue'
import BlockPalette from '@/components/reports/BlockPalette.vue'
import ReportCanvas from '@/components/reports/ReportCanvas.vue'
import AnnotationLayer from '@/components/reports/AnnotationLayer.vue'
import ExportPanel from '@/components/reports/ExportPanel.vue'
import BlockConfigPanel from '@/components/reports/BlockConfigPanel.vue'
import TemplateSelector from '@/components/reports/TemplateSelector.vue'
import ShareDialog from '@/components/reports/ShareDialog.vue'
import { useReportEditor } from '@/composables/useReportEditor'
import { useAnnotations } from '@/composables/useAnnotations'
import { usePermission } from '@/composables/usePermission'
import { useReportStore } from '@/stores/report'
import { confirm, toast } from '@/utils/feedback'
import type { ReportTemplate, ShareSettings } from '@/types/report'
import type { CreateAnnotationPayload } from '@/types/annotation'

const route = useRoute()
const router = useRouter()
const reportStore = useReportStore()
const { canEditContent } = usePermission()

const reportId = computed(() => Number(route.params.id))

// 分享状态以报告详情为准，分享弹窗创建/关闭后同步回 store
const shareToken = computed(() => reportStore.currentReport?.shareToken ?? null)
const shareHasPassword = computed(() => reportStore.currentReport?.hasSharePassword ?? false)

const {
  blocks,
  title,
  coverConfig,
  settings,
  loading,
  error,
  canUndo,
  canRedo,
  lastSavedLabel,
  load,
  addBlock,
  removeBlock,
  updateBlock,
  updateBlockConfig,
  updateTitle,
  updateCover,
  updateSettings,
  applyTemplate,
  beginHistory,
  commitBlocks,
  undo,
  redo,
  saveNow,
  retrySave,
} = useReportEditor(reportId)

// 移动端（<1024px）只读；预览模式与查看者角色同样不可编辑
const isMobile = useMediaQuery('(max-width: 1023px)')
const previewing = ref(false)
const editable = computed(
  () => canEditContent.value && !previewing.value && !isMobile.value && !loading.value,
)

// 批注：viewer 也可以参与讨论，移动端与预览模式只读
const {
  visibleAnnotations,
  activeId: activeAnnotationId,
  hideResolved,
  load: loadAnnotations,
  create: createAnnotation,
  connect: connectAnnotations,
  setActive: setActiveAnnotation,
} = useAnnotations(reportId)

const canAnnotate = computed(
  () => !isMobile.value && !previewing.value && !loading.value,
)

// 配置面板：当前选中的 block id 为 null 时关闭
const configBlockId = ref<string | null>(null)
const configBlock = computed(
  () => blocks.value.find((block) => block.id === configBlockId.value) ?? null,
)
const configOpen = computed(() => configBlock.value !== null)

const templateOpen = ref(false)
const versionOpen = ref(false)
const shareOpen = ref(false)
const aiCommand = ref('')
const aiInput = ref<HTMLInputElement | null>(null)

const saveStatusLabel = computed(() =>
  reportStore.isSaving
    ? '保存中…'
    : reportStore.isDirty
      ? '有未保存更改'
      : lastSavedLabel.value,
)

/** 加载报告；非法 id 或加载失败时提示并回到报告列表 */
async function handleLoad(): Promise<void> {
  if (!Number.isInteger(reportId.value) || reportId.value <= 0) {
    toast.error('报告 ID 无效')
    await router.replace('/reports')
    return
  }
  await load()
  if (error.value) {
    toast.error(error.value)
    await router.replace('/reports')
    return
  }
  connectAnnotations()
  void loadAnnotations().catch(() => {
    // 批注加载失败不阻断报告编辑，后续 WS 事件仍会触发重试
  })
}

/**
 * 创建批注前先保存报告：选区偏移来自当前 blocks，必须与服务器内容一致。
 * 保存成功后再创建，并把新批注设为激活状态（线程面板由后续任务接入）。
 */
async function handleCreateAnnotation(payload: CreateAnnotationPayload): Promise<void> {
  const saved = await saveNow()
  if (!saved) {
    toast.error('报告保存失败，请稍后重试')
    return
  }
  try {
    const created = await createAnnotation(payload)
    setActiveAnnotation(created.id)
  } catch (e: unknown) {
    toast.error(e instanceof Error ? e.message : '创建批注失败')
  }
}

onMounted(handleLoad)

function goBack(): void {
  router.push('/reports')
}

function togglePreview(): void {
  previewing.value = !previewing.value
  // 进入预览时关闭配置面板，避免遮挡画布
  if (previewing.value) configBlockId.value = null
}

function focusAiInput(): void {
  aiInput.value?.focus()
}

function submitAiCommand(): void {
  toast.info('AI 优化将在后续版本接入')
  aiCommand.value = ''
}

async function handleTemplateSelect(template: ReportTemplate): Promise<void> {
  // 有未保存修改时先确认，避免直接覆盖当前内容
  if (reportStore.isDirty) {
    const ok = await confirm('切换模板会替换当前内容，是否继续？')
    if (!ok) return
  }
  applyTemplate(template)
  templateOpen.value = false
}

function handleShare(): void {
  shareOpen.value = true
}

/** 分享创建/修改/关闭后同步报告详情中的分享字段，不触碰未保存的编辑内容 */
function handleShareUpdated(settings: ShareSettings | null): void {
  const report = reportStore.currentReport
  if (!report) return
  if (settings) {
    report.shareToken = settings.token
    report.sharePermission = settings.permission
    report.hasSharePassword = settings.hasPassword
  } else {
    report.shareToken = null
    report.sharePermission = 'view'
    report.hasSharePassword = false
  }
}

/** 全局快捷键：Cmd/Ctrl+S 保存，Cmd/Ctrl+Z 撤销，加 Shift 重做 */
function handleKeydown(event: KeyboardEvent): void {
  // 只读模式（预览/移动端）不处理任何编辑快捷键，也不拦截浏览器默认行为
  if (!editable.value) return
  if (!event.metaKey && !event.ctrlKey) return
  const key = event.key.toLowerCase()
  if (key === 's') {
    // 即使焦点在输入框/正文中也拦截浏览器默认保存
    event.preventDefault()
    void saveNow()
    return
  }
  if (key === 'z') {
    event.preventDefault()
    if (event.shiftKey) redo()
    else undo()
  }
}

onMounted(() => {
  window.addEventListener('keydown', handleKeydown)
})

onBeforeUnmount(() => {
  window.removeEventListener('keydown', handleKeydown)
})

// 离开编辑器：先尝试保存，失败时由用户决定是否放弃修改
onBeforeRouteLeave(async () => {
  if (!reportStore.isDirty) return true
  const ok = await saveNow()
  if (ok) return true
  return await confirm('保存失败，离开将丢失未保存的修改。仍要离开吗？', '未保存的修改', {
    confirmText: '仍要离开',
    cancelText: '留在页面',
    danger: true,
  })
})
</script>

<template>
  <div
    class="-m-6 flex h-[calc(100vh-4rem)] flex-col bg-[color:var(--color-canvas)] lg:-m-8"
  >
    <!-- 顶栏：返回、标题、保存状态与操作 -->
    <header
      class="flex h-14 flex-shrink-0 items-center gap-2 border-b border-neutral-200 bg-white px-3 dark:border-neutral-800 dark:bg-[color:var(--color-surface)]"
    >
      <button
        type="button"
        class="inline-flex h-8 w-8 flex-shrink-0 items-center justify-center rounded-md text-neutral-500 transition-colors hover:bg-neutral-100 hover:text-neutral-700 dark:text-neutral-400 dark:hover:bg-neutral-800 dark:hover:text-neutral-200"
        title="返回报告列表"
        aria-label="返回报告列表"
        @click="goBack"
      >
        <ArrowLeftIcon class="h-5 w-5" />
      </button>

      <input
        :value="title"
        type="text"
        maxlength="200"
        placeholder="未命名报告"
        :readonly="!editable"
        class="min-w-0 max-w-[280px] flex-1 rounded-md border border-transparent bg-transparent px-2 py-1 text-sm font-medium text-neutral-900 outline-none transition-colors placeholder:text-neutral-400 hover:border-neutral-200 focus:border-brand-400 focus:bg-white focus:ring-2 focus:ring-brand-500/15 read-only:cursor-default dark:text-neutral-100 dark:hover:border-neutral-700 dark:focus:bg-neutral-800"
        @input="updateTitle(($event.target as HTMLInputElement).value)"
      >

      <span v-if="canEditContent" class="flex-shrink-0 text-[11px] text-neutral-400">
        {{ saveStatusLabel }}
      </span>

      <button
        v-if="canEditContent && reportStore.saveError"
        type="button"
        class="inline-flex h-6 w-6 flex-shrink-0 items-center justify-center rounded text-red-500 transition-colors hover:bg-red-50 dark:hover:bg-red-500/10"
        title="保存失败，点击重试"
        aria-label="保存失败，点击重试"
        @click="retrySave"
      >
        <ExclamationCircleIcon class="h-4 w-4" />
      </button>
      <span
        v-if="canEditContent && reportStore.saveError"
        class="hidden max-w-[140px] flex-shrink-0 truncate text-[11px] text-red-500 sm:inline"
        :title="reportStore.saveError"
      >
        {{ reportStore.saveError }}
      </span>

      <div class="ml-auto flex flex-shrink-0 items-center gap-1.5">
        <!-- 撤销/重做：仅编辑态展示 -->
        <div v-if="editable" class="flex items-center">
          <button
            type="button"
            class="inline-flex h-8 w-8 items-center justify-center rounded-md text-neutral-500 transition-colors hover:bg-neutral-100 hover:text-neutral-700 disabled:cursor-not-allowed disabled:opacity-40 dark:text-neutral-400 dark:hover:bg-neutral-800 dark:hover:text-neutral-200"
            title="撤销 (Ctrl/Cmd+Z)"
            aria-label="撤销"
            :disabled="!canUndo"
            @click="undo"
          >
            <ArrowUturnLeftIcon class="h-4 w-4" />
          </button>
          <button
            type="button"
            class="inline-flex h-8 w-8 items-center justify-center rounded-md text-neutral-500 transition-colors hover:bg-neutral-100 hover:text-neutral-700 disabled:cursor-not-allowed disabled:opacity-40 dark:text-neutral-400 dark:hover:bg-neutral-800 dark:hover:text-neutral-200"
            title="重做 (Ctrl/Cmd+Shift+Z)"
            aria-label="重做"
            :disabled="!canRedo"
            @click="redo"
          >
            <ArrowUturnRightIcon class="h-4 w-4" />
          </button>
        </div>

        <AppButton
          v-if="!isMobile"
          size="sm"
          variant="secondary"
          @click="togglePreview"
        >
          <EyeIcon class="h-4 w-4" />
          {{ previewing ? '退出预览' : '预览' }}
        </AppButton>

        <AppButton
          size="sm"
          variant="secondary"
          @click="versionOpen = true"
        >
          <ClockIcon class="h-4 w-4" />
          版本
        </AppButton>

        <AppButton
          v-if="canEditContent && !isMobile && !previewing"
          size="sm"
          variant="secondary"
          @click="focusAiInput"
        >
          <SparklesIcon class="h-4 w-4" />
          AI 优化
        </AppButton>

        <AppButton
          v-if="canEditContent && !isMobile && !previewing"
          size="sm"
          variant="secondary"
          @click="templateOpen = true"
        >
          <Squares2X2Icon class="h-4 w-4" />
          模板
        </AppButton>
      </div>
    </header>

    <!-- 移动端只读提示 -->
    <div
      v-if="isMobile"
      class="flex flex-shrink-0 items-center gap-2 border-b border-amber-200 bg-amber-50 px-4 py-2 text-xs text-amber-700 dark:border-amber-500/30 dark:bg-amber-500/10 dark:text-amber-300"
    >
      <ExclamationCircleIcon class="h-4 w-4 flex-shrink-0" />
      当前为移动端只读预览，请使用桌面端编辑报告。
    </div>

    <!-- 查看者只读提示 -->
    <div
      v-if="!canEditContent && !isMobile"
      class="flex flex-shrink-0 items-center gap-2 border-b border-amber-200 bg-amber-50 px-4 py-2 text-xs text-amber-700 dark:border-amber-500/30 dark:bg-amber-500/10 dark:text-amber-300"
    >
      <ExclamationCircleIcon class="h-4 w-4 flex-shrink-0" />
      当前角色为查看者，报告内容只读；你仍可以在右侧导出报告。
    </div>

    <!-- AI 指令栏：移动端、预览模式、查看者与加载中隐藏 -->
    <div
      v-if="canEditContent && !isMobile && !previewing && !loading"
      class="flex flex-shrink-0 items-center gap-2 border-b border-neutral-200 bg-white px-4 py-2 dark:border-neutral-800 dark:bg-[color:var(--color-surface)]"
    >
      <SparklesIcon class="h-4 w-4 flex-shrink-0 text-brand-500 dark:text-brand-400" />
      <input
        ref="aiInput"
        v-model="aiCommand"
        type="text"
        placeholder="描述你希望 AI 如何优化这份报告…"
        class="min-w-0 flex-1 rounded-md border border-neutral-200 bg-white px-2.5 py-1.5 text-xs text-neutral-700 placeholder:text-neutral-400 focus:border-brand-400 focus:outline-none focus:ring-2 focus:ring-brand-500/15 dark:border-neutral-700 dark:bg-neutral-800 dark:text-neutral-200"
        @keydown.enter.prevent="submitAiCommand"
      >
      <AppButton
        size="sm"
        @click="submitAiCommand"
      >
        提交
      </AppButton>
    </div>

    <!-- 主体：组件面板 / 画布 / 导出设置 -->
    <div class="flex min-h-0 flex-1">
      <BlockPalette
        v-if="editable"
        class="border-r border-neutral-200 bg-white p-2 dark:border-neutral-800 dark:bg-[color:var(--color-surface)]"
        @drag-start="beginHistory"
        @add="addBlock"
      />

      <div class="relative min-w-0 flex-1">
        <div
          v-if="loading"
          class="absolute inset-0 z-10 flex items-center justify-center bg-white/70 text-sm text-neutral-500 dark:bg-neutral-900/60 dark:text-neutral-400"
        >
          正在加载报告…
        </div>

        <ReportCanvas
          v-model="blocks"
          :editable="editable"
          :preview="previewing"
          :report-title="title"
          :cover-config="coverConfig"
          :settings="settings"
          @drag-start="beginHistory"
          @change="commitBlocks"
          @configure="configBlockId = $event"
          @remove="removeBlock"
          @update="updateBlock"
        >
          <template #overlay>
            <AnnotationLayer
              :annotations="visibleAnnotations"
              :active-id="activeAnnotationId"
              :can-annotate="canAnnotate"
              :is-mobile="isMobile"
              :hide-resolved="hideResolved"
              @create="handleCreateAnnotation"
              @select="setActiveAnnotation"
            />
          </template>
        </ReportCanvas>
      </div>

      <ExportPanel
        v-if="!isMobile && !previewing && !loading"
        :report-id="reportId"
        :cover-config="coverConfig"
        :settings="settings"
        :before-export="saveNow"
        :can-share="canEditContent"
        :readonly="!canEditContent"
        @update:cover-config="updateCover"
        @update:settings="updateSettings"
        @share="handleShare"
      />
    </div>

    <!-- 组件配置抽屉 -->
    <BlockConfigPanel
      v-if="editable"
      :open="configOpen"
      :block="configBlock"
      :cover-config="coverConfig"
      :project-id="reportStore.currentReport?.projectId"
      @close="configBlockId = null"
      @update="updateBlockConfig"
      @update-cover="updateCover"
    />

    <!-- 模板选择 -->
    <TemplateSelector
      :open="templateOpen"
      @close="templateOpen = false"
      @select="handleTemplateSelect"
    />

    <!-- 分享管理 -->
    <ShareDialog
      :open="shareOpen"
      :report-id="reportId"
      :share-token="shareToken"
      :has-password="shareHasPassword"
      @close="shareOpen = false"
      @updated="handleShareUpdated"
    />

    <!-- 版本历史弹窗（占位） -->
    <Teleport to="body">
      <div
        v-if="versionOpen"
        class="fixed inset-0 z-[1000] flex items-center justify-center bg-neutral-900/60 p-4 backdrop-blur-sm"
        @click.self="versionOpen = false"
      >
        <div
          class="w-full max-w-md rounded-2xl border border-[color:var(--color-border)] bg-[color:var(--color-surface-elevated)] p-6 shadow-overlay"
          role="dialog"
          aria-modal="true"
          aria-label="版本历史"
        >
          <div class="flex items-start justify-between gap-4">
            <div>
              <h3 class="text-base font-semibold text-neutral-900 dark:text-neutral-100">
                版本历史
              </h3>
              <p class="mt-1 text-xs text-neutral-500">
                当前版本 v{{ reportStore.currentReport?.version ?? '—' }}
              </p>
            </div>
            <button
              type="button"
              class="rounded p-1 text-neutral-400 transition-colors hover:bg-neutral-100 hover:text-neutral-700 dark:hover:bg-neutral-800 dark:hover:text-neutral-200"
              aria-label="关闭版本弹窗"
              @click="versionOpen = false"
            >
              <XMarkIcon class="h-5 w-5" />
            </button>
          </div>

          <p
            class="mt-4 rounded-lg border border-dashed border-neutral-200 px-4 py-6 text-center text-xs leading-relaxed text-neutral-400 dark:border-neutral-700"
          >
            版本快照与回滚能力将在后续版本接入。
          </p>

          <div class="mt-5 flex justify-end">
            <AppButton
              size="sm"
              variant="secondary"
              @click="versionOpen = false"
            >
              关闭
            </AppButton>
          </div>
        </div>
      </div>
    </Teleport>
  </div>
</template>

<style>
/*
 * 拖拽占位样式必须为非 scoped：从组件面板拖出时，Sortable 克隆的是面板内的
 * 按钮元素，不会带上画布的 scoped 属性，因此画布内的 .block-ghost 不生效。
 */
.block-ghost {
  opacity: 0.45;
  border: 2px dashed #6366f1;
  background: #eef0ff;
}
</style>
