<script setup lang="ts">
import { computed } from 'vue'
import { SparklesIcon } from '@heroicons/vue/24/outline'

const props = defineProps<{
  config: Record<string, unknown>
  data: Record<string, unknown>
  editable: boolean
}>()

const content = computed(() =>
  typeof props.config.content === 'string' ? props.config.content.trim() : '',
)

/** autoRefresh 本阶段只作为配置标签展示 */
const autoRefresh = computed(() => props.config.autoRefresh === true)
</script>

<template>
  <div class="relative overflow-hidden rounded-lg border border-brand-200 bg-brand-50/60 p-5">
    <div class="flex items-start justify-between gap-3">
      <p class="text-sm font-medium text-brand-700">市场洞察</p>

      <div class="flex flex-shrink-0 items-center gap-2">
        <span
          v-if="autoRefresh"
          class="rounded-full border border-brand-200 bg-white px-2 py-0.5 text-[10px] text-brand-600"
        >
          自动刷新
        </span>
        <span
          class="inline-flex items-center gap-1 rounded-full bg-brand-500 px-2.5 py-1 text-[10px] font-medium text-white"
        >
          <SparklesIcon class="h-3 w-3" />
          AI 洞察
        </span>
      </div>
    </div>

    <p v-if="content" class="mt-3 whitespace-pre-line text-sm leading-relaxed text-neutral-700">
      {{ content }}
    </p>
    <p v-else class="mt-3 text-sm italic text-neutral-400">点击配置输入 AI 洞察</p>
  </div>
</template>
