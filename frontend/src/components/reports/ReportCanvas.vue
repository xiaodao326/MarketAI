<script setup lang="ts">
import { computed } from 'vue'
import { VueDraggable } from 'vue-draggable-plus'
import type { CoverConfig, ReportBlock, ReportBlockType, ReportSettings } from '@/types/report'
import BlockRenderer from './BlockRenderer.vue'

const props = defineProps<{
  editable: boolean
  preview: boolean
  reportTitle?: string
  coverConfig?: CoverConfig
  settings?: ReportSettings
}>()

/** 预览模式下受 showCharts 开关控制的图表类 block */
const CHART_TYPES: ReportBlockType[] = ['trend_chart', 'bar_chart', 'pie_chart', 'radar']

/**
 * 编辑模式始终渲染全部 block；预览模式在 showCharts=false 时隐藏图表。
 */
const visibleBlocks = computed(() => {
  if (!props.preview || props.settings?.showCharts !== false) return blocks.value
  return blocks.value.filter((block) => !CHART_TYPES.includes(block.type))
})

/** 仅预览模式应用 showLogo/showDataSources 开关，编辑模式始终展示 */
const showLogo = computed(() => !props.preview || props.settings?.showLogo !== false)
const showDataSources = computed(
  () => !props.preview || props.settings?.showDataSources !== false,
)

const emit = defineEmits<{
  'drag-start': []
  change: []
  configure: [id: string]
  remove: [id: string]
  update: [id: string, patch: Partial<Pick<ReportBlock, 'config' | 'data'>>]
}>()

/** 父组件通过 v-model 传入 blocks；拖拽排序会直接改写该数组 */
const blocks = defineModel<ReportBlock[]>({ required: true })

/** 拖拽结束/从面板拖入后通知页面归一化 order 并触发保存 */
function handleChange(): void {
  emit('change')
}

function handleUpdate(id: string, patch: Partial<Pick<ReportBlock, 'config' | 'data'>>): void {
  emit('update', id, patch)
}
</script>

<template>
  <div class="h-full overflow-y-auto bg-neutral-100 p-6 dark:bg-neutral-950 lg:p-10">
    <div class="mx-auto w-[794px] max-w-full">
      <div class="relative flex min-h-[1123px] flex-col bg-white p-12 text-neutral-900 shadow-xl">
        <!-- draggable 只匹配真实 block，避免空状态/底部提示干扰排序索引 -->
        <VueDraggable
          v-model="blocks"
          class="flex flex-1 flex-col gap-4"
          group="report-blocks"
          draggable=".report-block-item"
          handle=".block-drag-handle"
          :animation="180"
          ghost-class="block-ghost"
          chosen-class="block-chosen"
          drag-class="block-drag"
          @start="emit('drag-start')"
          @end="handleChange"
          @add="handleChange"
        >
          <BlockRenderer
            v-for="block in visibleBlocks"
            :key="block.id"
            class="report-block-item"
            :data-block-id="block.id"
            :block="block"
            :editable="editable"
            :report-title="reportTitle"
            :cover-config="coverConfig"
            :show-logo="showLogo"
            :show-data-sources="showDataSources"
            @configure="emit('configure', $event)"
            @remove="emit('remove', $event)"
            @update="handleUpdate"
          />

          <!-- 空状态：仍位于 drop target 内，可直接拖入 -->
          <div
            v-if="blocks.length === 0"
            class="flex min-h-[240px] items-center justify-center rounded-xl border-2 border-dashed border-neutral-200 text-sm text-neutral-400"
          >
            从左侧拖拽组件开始
          </div>

          <!-- 底部拖拽提示，预览模式隐藏 -->
          <div
            v-if="editable && !preview"
            class="mt-auto flex h-14 items-center justify-center rounded-xl border-2 border-dashed border-brand-300 text-xs text-brand-500"
          >
            拖拽组件到此处
          </div>
        </VueDraggable>

        <!-- 批注高亮层：覆盖在纸张内容上，点击高亮不干扰拖拽/编辑 -->
        <slot name="overlay" />
      </div>
    </div>
  </div>
</template>

<style scoped>
.block-ghost {
  opacity: 0.45;
  border: 2px dashed #6366f1;
  background: #eef0ff;
}

.block-chosen {
  box-shadow: 0 4px 14px rgba(99, 102, 241, 0.16);
}

.block-drag {
  box-shadow: 0 12px 28px rgba(24, 24, 27, 0.18);
}
</style>
