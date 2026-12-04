<script setup lang="ts">
import { computed } from 'vue'
import type { CoverConfig } from '@/types/report'

const props = withDefaults(
  defineProps<{
    config: Record<string, unknown>
    data: Record<string, unknown>
    editable: boolean
    reportTitle?: string
    coverConfig?: CoverConfig
    /** 预览模式下由设置项控制；编辑模式始终显示 */
    showLogo?: boolean
  }>(),
  { showLogo: true },
)

const DEFAULT_BRAND_COLOR = '#6366F1'

/** 仅接受非空字符串，避免未知类型污染展示 */
function readString(value: unknown): string {
  return typeof value === 'string' ? value.trim() : ''
}

const title = computed(() => readString(props.reportTitle) || '市场分析报告')

// 副标题以报告级 coverConfig 为权威来源，块级 config 仅作为旧模板/种子的回退
const subtitle = computed(
  () => readString(props.coverConfig?.subtitle) || readString(props.config.subtitle),
)

const brandLogo = computed(() => readString(props.coverConfig?.brandLogo))
const brandColor = computed(() => readString(props.coverConfig?.brandColor) || DEFAULT_BRAND_COLOR)
const logoGradient = computed(() => `linear-gradient(135deg, ${brandColor.value} 0%, #8B5CF6 100%)`)
</script>

<template>
  <div class="relative overflow-hidden rounded-xl border border-neutral-200 bg-white">
    <!-- 主色装饰条 -->
    <div class="h-1.5 w-full" :style="{ backgroundColor: brandColor }"></div>

    <div class="relative flex flex-col gap-8 px-10 py-12 sm:flex-row sm:items-center">
      <!-- 主色光晕装饰 -->
      <div
        class="pointer-events-none absolute -right-16 -top-16 h-48 w-48 rounded-full opacity-10 blur-2xl"
        :style="{ backgroundColor: brandColor }"
      ></div>

      <div class="relative flex-1">
        <span
          class="inline-flex items-center rounded-full px-3 py-1 text-xs font-medium text-white"
          :style="{ backgroundColor: brandColor }"
        >
          市场分析报告
        </span>
        <h1 class="mt-4 text-3xl font-bold tracking-tight text-neutral-900">{{ title }}</h1>
        <p v-if="subtitle" class="mt-3 max-w-xl text-sm leading-relaxed text-neutral-500">
          {{ subtitle }}
        </p>
        <p class="mt-8 text-xs text-neutral-400">MarketAI · 市场需求分析平台</p>
      </div>

      <div v-if="showLogo" class="relative flex-shrink-0">
        <img
          v-if="brandLogo"
          :src="brandLogo"
          alt="品牌 Logo"
          class="h-24 w-24 rounded-2xl border border-neutral-200 bg-white object-contain p-2"
        />
        <!-- 无 Logo 时使用品牌渐变占位 -->
        <div
          v-else
          class="flex h-24 w-24 items-center justify-center rounded-2xl text-xl font-semibold text-white shadow-lg"
          :style="{ backgroundImage: logoGradient }"
        >
          AI
        </div>
      </div>
    </div>
  </div>
</template>
