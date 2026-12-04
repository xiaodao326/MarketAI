<script setup lang="ts">
import { computed } from 'vue'
import type { Component } from 'vue'
import { Cog6ToothIcon, EllipsisVerticalIcon, TrashIcon } from '@heroicons/vue/24/outline'
import type { CoverConfig, ReportBlock, ReportBlockType } from '@/types/report'
import { getPreviewData } from '@/utils/reportBlocks'
import CoverBlock from './blocks/CoverBlock.vue'
import ScoreBlock from './blocks/ScoreBlock.vue'
import TrendChartBlock from './blocks/TrendChartBlock.vue'
import BarChartBlock from './blocks/BarChartBlock.vue'
import PieChartBlock from './blocks/PieChartBlock.vue'
import RadarChartBlock from './blocks/RadarChartBlock.vue'
import TableBlock from './blocks/TableBlock.vue'
import PersonaBlock from './blocks/PersonaBlock.vue'
import PainPointsBlock from './blocks/PainPointsBlock.vue'
import OpportunityGridBlock from './blocks/OpportunityGridBlock.vue'
import AIInsightBlock from './blocks/AIInsightBlock.vue'
import RichTextBlock from './blocks/RichTextBlock.vue'
import PageBreakBlock from './blocks/PageBreakBlock.vue'

const props = withDefaults(
  defineProps<{
    block: ReportBlock
    editable: boolean
    reportTitle?: string
    coverConfig?: CoverConfig
    /** 预览模式下的封面 Logo 开关；编辑模式由画布传 true */
    showLogo?: boolean
    /** 预览模式下的数据来源注释开关；编辑模式由画布传 true */
    showDataSources?: boolean
    /** 是否在 block.data 为空时回退示例数据；公开分享页传 false，避免展示虚构内容 */
    useDemoData?: boolean
  }>(),
  {
    showLogo: true,
    showDataSources: true,
    useDemoData: true,
  },
)

const emit = defineEmits<{
  configure: [id: string]
  remove: [id: string]
  update: [id: string, patch: Partial<Pick<ReportBlock, 'config' | 'data'>>]
}>()

/** 13 种 block 类型到渲染组件的映射 */
const componentMap: Record<ReportBlockType, Component> = {
  cover: CoverBlock,
  score: ScoreBlock,
  trend_chart: TrendChartBlock,
  bar_chart: BarChartBlock,
  pie_chart: PieChartBlock,
  radar: RadarChartBlock,
  table: TableBlock,
  persona: PersonaBlock,
  pain_points: PainPointsBlock,
  opportunity_grid: OpportunityGridBlock,
  ai_insight: AIInsightBlock,
  rich_text: RichTextBlock,
  page_break: PageBreakBlock,
}

/** 后端/旧模板可能带来未知 type，查不到时渲染占位而不是崩溃 */
function resolveComponent(type: string): Component | undefined {
  return (componentMap as Record<string, Component | undefined>)[type]
}

const blockComponent = computed(() => resolveComponent(props.block.type))

/** block.data 为空时：编辑/预览回退示例数据，公开分享页直接使用原始数据 */
const resolvedData = computed(() => (props.useDemoData ? getPreviewData(props.block) : props.block.data))

/** 封面/评分 block 额外接收展示开关，其他 block 只接收 config/data/editable */
const extraProps = computed(() => {
  if (props.block.type === 'cover') {
    return {
      reportTitle: props.reportTitle,
      coverConfig: props.coverConfig,
      showLogo: props.showLogo,
    }
  }
  if (props.block.type === 'score') {
    return { showDataSources: props.showDataSources }
  }
  return {}
})

/** 富文本等子组件更新 config 时合并回块配置，再由页面统一保存 */
function handleConfigUpdate(patch: Record<string, unknown>): void {
  emit('update', props.block.id, { config: { ...props.block.config, ...patch } })
}
</script>

<template>
  <div
    class="group relative rounded-lg border border-transparent transition-colors hover:border-brand-400"
  >
    <component
      :is="blockComponent"
      v-if="blockComponent"
      :config="block.config"
      :data="resolvedData"
      :editable="editable"
      :use-demo-data="useDemoData"
      v-bind="extraProps"
      @update:config="handleConfigUpdate"
    />
    <div
      v-else
      class="flex min-h-[120px] items-center justify-center rounded-lg border border-dashed border-neutral-300 bg-neutral-50 text-sm text-neutral-400"
    >
      不支持的组件类型：{{ block.type }}
    </div>

    <!-- 编辑态操作区：悬停或键盘聚焦时显示 -->
    <div
      v-if="editable"
      class="pointer-events-none absolute right-2 top-2 z-10 flex items-center gap-1 rounded-md border border-neutral-200 bg-white/95 p-1 opacity-0 shadow-sm transition-opacity focus-within:pointer-events-auto focus-within:opacity-100 group-hover:pointer-events-auto group-hover:opacity-100"
    >
      <button
        type="button"
        class="block-drag-handle inline-flex h-6 w-6 cursor-grab items-center justify-center rounded text-neutral-400 hover:bg-neutral-100 hover:text-neutral-700 active:cursor-grabbing"
        title="拖动排序"
        aria-label="拖动排序"
        @click.stop
      >
        <EllipsisVerticalIcon class="h-4 w-4" />
      </button>
      <button
        type="button"
        class="inline-flex h-6 w-6 items-center justify-center rounded text-neutral-400 hover:bg-neutral-100 hover:text-neutral-700"
        title="配置"
        aria-label="配置组件"
        @click.stop="emit('configure', block.id)"
      >
        <Cog6ToothIcon class="h-4 w-4" />
      </button>
      <button
        type="button"
        class="inline-flex h-6 w-6 items-center justify-center rounded text-neutral-400 hover:bg-red-50 hover:text-red-500"
        title="删除"
        aria-label="删除组件"
        @click.stop="emit('remove', block.id)"
      >
        <TrashIcon class="h-4 w-4" />
      </button>
    </div>
  </div>
</template>
