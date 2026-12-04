<script setup lang="ts">
import { ref } from 'vue'
import { VueDraggable } from 'vue-draggable-plus'
import type { ReportBlock, ReportBlockType } from '@/types/report'
import type { BlockDefinition } from '@/utils/reportBlocks'
import { BLOCK_LIST, createBlock } from '@/utils/reportBlocks'

const props = withDefaults(defineProps<{ disabled?: boolean }>(), { disabled: false })

const emit = defineEmits<{
  'drag-start': []
  add: [type: ReportBlockType]
}>()

/** 面板是 Sortable 的克隆源，列表本身不参与排序 */
const paletteItems = ref<BlockDefinition[]>(BLOCK_LIST)

/** 拖入画布时把定义克隆成独立 block，保证 id 唯一 */
function cloneDefinition(definition: BlockDefinition): ReportBlock {
  return createBlock(definition.type, 0)
}

function handleAdd(type: ReportBlockType): void {
  if (props.disabled) return
  emit('add', type)
}
</script>

<template>
  <div class="flex h-full w-[140px] flex-col">
    <!-- report-block-item 供画布 Sortable 识别拖入的真实 block -->
    <VueDraggable
      v-model="paletteItems"
      class="flex-1 space-y-2 overflow-y-auto pr-1"
      :group="{ name: 'report-blocks', pull: 'clone', put: false }"
      :sort="false"
      :clone="cloneDefinition"
      ghost-class="block-ghost"
      :disabled="disabled"
      @start="emit('drag-start')"
    >
      <button
        v-for="definition in paletteItems"
        :key="definition.type"
        type="button"
        :disabled="disabled"
        class="report-block-item flex w-full flex-col items-start gap-1 rounded-lg border border-neutral-200 bg-white p-2 text-left transition-colors hover:border-brand-400 hover:bg-brand-50 disabled:cursor-not-allowed disabled:opacity-50 dark:border-neutral-700 dark:bg-neutral-800 dark:hover:border-brand-500 dark:hover:bg-neutral-700"
        @click="handleAdd(definition.type)"
      >
        <component
          :is="definition.icon"
          class="h-4 w-4 text-brand-500 dark:text-brand-400"
          aria-hidden="true"
        />
        <span class="text-xs font-medium text-neutral-700 dark:text-neutral-200">
          {{ definition.label }}
        </span>
        <span class="line-clamp-2 text-[10px] leading-snug text-neutral-400 dark:text-neutral-400">
          {{ definition.description }}
        </span>
      </button>
    </VueDraggable>
  </div>
</template>
