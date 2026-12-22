<script setup lang="ts">
import { computed } from 'vue'
import { CircleStackIcon } from '@heroicons/vue/24/outline'
import AppCard from '@/components/ui/AppCard.vue'
import AppButton from '@/components/ui/AppButton.vue'
import AppBadge from '@/components/ui/AppBadge.vue'
import { SOURCE_META, CATEGORY_META } from '@/utils/datasourceMeta'
import type { SourceMeta } from '@/utils/datasourceMeta'
import type { DataSource, DataSourceStatus, SourceStatsItem } from '@/types/datasource'

const props = defineProps<{
  source: DataSource
  mode?: 'connected' | 'available'
  stats?: SourceStatsItem
  busy?: boolean
}>()

const emit = defineEmits<{
  configure: []
  toggle: []
  sync: []
  upload: []
  preview: []
}>()

/** 未知 code 的兜底元数据，避免页面因新增数据源而报错 */
const FALLBACK_META: SourceMeta = {
  description: '该数据源暂无描述信息',
  icon: CircleStackIcon,
  brandColor: 'bg-neutral-100 text-neutral-500 dark:bg-neutral-700/40 dark:text-neutral-300',
  configSchema: [],
}

const meta = computed<SourceMeta>(() => SOURCE_META[props.source.code] ?? FALLBACK_META)
const categoryLabel = computed(() => CATEGORY_META[props.source.category]?.label ?? props.source.category)
const isCustomUpload = computed(() => props.source.code === 'custom_upload')
const todayRecords = computed(() => props.stats?.todayRecords ?? 0)

const frequencyLabel = computed(() => {
  const hours = props.source.syncIntervalHours
  return !hours || hours <= 0 ? '手动' : `每 ${hours} 小时`
})

const STATUS_META: Record<
  DataSourceStatus,
  { label: string; dot: string; pulse: boolean; textClass: string }
> = {
  healthy:  { label: '运行正常', dot: 'bg-emerald-500', pulse: true,  textClass: 'text-emerald-700 dark:text-emerald-400' },
  warning:  { label: '存在警告', dot: 'bg-amber-500',   pulse: false, textClass: 'text-amber-700 dark:text-amber-400' },
  error:    { label: '同步异常', dot: 'bg-red-500',     pulse: false, textClass: 'text-red-600 dark:text-red-400' },
  disabled: { label: '未启用',   dot: 'bg-neutral-400', pulse: false, textClass: 'text-neutral-500 dark:text-neutral-400' },
}

const statusMeta = computed(() => {
  if (!props.source.enabled) return STATUS_META.disabled
  return STATUS_META[props.source.status] ?? STATUS_META.disabled
})

const BADGE_TONE: Record<string, 'success' | 'brand' | 'accent'> = {
  推荐: 'success',
  Pro: 'brand',
  自定义: 'accent',
}

const badgeTone = computed<'success' | 'brand' | 'accent' | 'neutral'>(() => {
  const badge = meta.value.badge
  return badge ? (BADGE_TONE[badge] ?? 'neutral') : 'neutral'
})
</script>

<template>
  <AppCard
    padding="md"
    :class="[
      'flex flex-col h-full transition-all',
      source.enabled
        ? 'border-[color:var(--color-border)]'
        : 'opacity-90 hover:opacity-100',
    ]"
  >
    <!-- 顶部：图标 + 名称 + 分类/状态 -->
    <div class="flex items-start justify-between gap-3">
      <div class="flex items-start gap-3 min-w-0 flex-1">
        <div
          :class="[
            'w-10 h-10 rounded-xl ring-1 ring-inset flex items-center justify-center flex-shrink-0',
            meta.brandColor,
          ]"
        >
          <component :is="meta.icon" class="w-5 h-5" />
        </div>
        <div class="min-w-0 flex-1">
          <div class="flex items-center gap-1.5 flex-wrap">
            <h3 class="text-[15px] font-semibold text-neutral-900 dark:text-neutral-100 truncate">
              {{ source.name }}
            </h3>
            <AppBadge v-if="!source.connectorAvailable && !isCustomUpload" tone="neutral">待接入</AppBadge>
            <AppBadge v-else-if="meta.badge" :tone="badgeTone">{{ meta.badge }}</AppBadge>
          </div>
          <div class="flex items-center gap-2 mt-1 text-[11px]">
            <span class="text-neutral-400">{{ categoryLabel }}</span>
            <span class="text-neutral-300 dark:text-neutral-600">·</span>
            <span :class="['inline-flex items-center gap-1.5 font-medium', statusMeta.textClass]">
              <span class="relative flex w-1.5 h-1.5">
                <span
                  v-if="statusMeta.pulse"
                  :class="['absolute inline-flex w-full h-full rounded-full opacity-75 animate-ping', statusMeta.dot]"
                />
                <span :class="['relative inline-flex w-1.5 h-1.5 rounded-full', statusMeta.dot]" />
              </span>
              {{ statusMeta.label }}
            </span>
          </div>
        </div>
      </div>

      <!-- 启停开关按钮 -->
      <button
        v-if="!isCustomUpload"
        type="button"
        role="switch"
        :aria-checked="source.enabled"
        :disabled="busy || (!source.enabled && !source.connectorAvailable)"
        :title="source.enabled ? '点击禁用该数据源' : '点击启用该数据源'"
        :class="[
          'relative inline-flex h-5 w-9 flex-shrink-0 items-center rounded-full transition-colors focus:outline-none disabled:opacity-40 disabled:cursor-not-allowed mt-0.5',
          source.enabled ? 'bg-brand-600' : 'bg-neutral-300 dark:bg-neutral-700',
        ]"
        @click="emit('toggle')"
      >
        <span
          :class="[
            'inline-block h-3.5 w-3.5 transform rounded-full bg-white shadow-xs transition-transform',
            source.enabled ? 'translate-x-[18px]' : 'translate-x-[3px]',
          ]"
        />
      </button>
    </div>

    <!-- 描述 -->
    <p class="text-xs text-neutral-500 dark:text-neutral-400 mt-3 leading-relaxed line-clamp-2 flex-1">
      {{ meta.description }}
    </p>

    <!-- 已启用指标条 -->
    <div
      v-if="source.enabled && !isCustomUpload"
      class="mt-3 px-3 py-2 rounded-lg bg-[color:var(--color-surface-muted)]/70 flex items-center justify-between text-[11px]"
    >
      <span class="text-neutral-500 dark:text-neutral-400">
        同步周期：<strong class="font-medium text-neutral-700 dark:text-neutral-200">{{ frequencyLabel }}</strong>
      </span>
      <span class="text-neutral-500 dark:text-neutral-400 tabular-nums">
        今日写入：<strong class="font-medium text-neutral-700 dark:text-neutral-200">{{ todayRecords.toLocaleString() }} 条</strong>
      </span>
    </div>

    <!-- 统一操作区 -->
    <div class="mt-4 pt-3 border-t border-[color:var(--color-border)] flex items-center justify-between gap-2 flex-wrap">
      <template v-if="isCustomUpload">
        <AppButton size="sm" variant="primary" @click="emit('upload')">
          上传自定义数据
        </AppButton>
      </template>
      <template v-else>
        <div class="flex items-center gap-1.5">
          <AppButton
            v-if="source.connectorAvailable"
            size="sm"
            variant="secondary"
            @click="emit('preview')"
          >
            实时试抓
          </AppButton>
          <AppButton size="sm" variant="ghost" @click="emit('configure')">
            配置
          </AppButton>
        </div>
        <AppButton
          v-if="source.enabled"
          size="sm"
          variant="ghost"
          :disabled="busy"
          @click="emit('sync')"
        >
          立即同步
        </AppButton>
        <AppButton
          v-else
          size="sm"
          variant="primary"
          :disabled="busy || !source.connectorAvailable"
          @click="emit('toggle')"
        >
          启用
        </AppButton>
      </template>
    </div>
  </AppCard>
</template>

<style scoped>
.line-clamp-2 {
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
</style>
