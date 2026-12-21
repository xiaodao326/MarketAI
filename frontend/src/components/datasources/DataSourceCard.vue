<script setup lang="ts">
import { computed } from 'vue'
import { CircleStackIcon } from '@heroicons/vue/24/outline'
import AppCard from '@/components/ui/AppCard.vue'
import AppButton from '@/components/ui/AppButton.vue'
import AppBadge from '@/components/ui/AppBadge.vue'
import { SOURCE_META } from '@/utils/datasourceMeta'
import type { SourceMeta } from '@/utils/datasourceMeta'
import type { DataSource, DataSourceStatus, SourceStatsItem } from '@/types/datasource'

const props = defineProps<{
  source: DataSource
  mode: 'connected' | 'available'
  stats?: SourceStatsItem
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

const isCustomUpload = computed(() => props.source.code === 'custom_upload')

const todayRecords = computed(() => props.stats?.todayRecords ?? 0)

// 0 表示仅手动触发，其余按小时展示
const frequencyLabel = computed(() => {
  const hours = props.source.syncIntervalHours
  return !hours || hours <= 0 ? '手动' : `每 ${hours} 小时`
})

const STATUS_META: Record<
  DataSourceStatus,
  { label: string; dot: string; pulse: boolean }
> = {
  healthy: { label: '运行正常', dot: 'bg-emerald-500', pulse: true },
  warning: { label: '存在警告', dot: 'bg-amber-500', pulse: false },
  error: { label: '同步异常', dot: 'bg-red-500', pulse: false },
  disabled: { label: '已禁用', dot: 'bg-neutral-400', pulse: false },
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
  <!-- 已连接：桌面为横向行，移动端堆叠为卡片 -->
  <AppCard v-if="mode === 'connected'" padding="md">
    <div class="flex flex-col sm:flex-row sm:items-center gap-4">
      <!-- 图标与名称 -->
      <div class="flex items-start gap-3 flex-1 min-w-0">
        <div
          :class="[
            'w-11 h-11 rounded-xl ring-1 ring-inset flex items-center justify-center flex-shrink-0',
            meta.brandColor,
          ]"
        >
          <component :is="meta.icon" class="w-5 h-5" />
        </div>
        <div class="min-w-0 flex-1">
          <div class="flex items-center gap-2 flex-wrap">
            <h3 class="text-[15px] font-semibold text-neutral-900 dark:text-neutral-100 truncate">
              {{ source.name }}
            </h3>
            <span class="inline-flex items-center gap-1.5 text-xs text-neutral-500 dark:text-neutral-400">
              <span class="relative flex w-2 h-2">
                <span
                  v-if="statusMeta.pulse"
                  :class="[
                    'absolute inline-flex w-full h-full rounded-full opacity-75 animate-ping',
                    statusMeta.dot,
                  ]"
                ></span>
                <span :class="['relative inline-flex w-2 h-2 rounded-full', statusMeta.dot]"></span>
              </span>
              {{ statusMeta.label }}
            </span>
          </div>
          <p class="text-xs text-neutral-500 dark:text-neutral-400 mt-0.5 line-clamp-1">
            {{ meta.description }}
          </p>
        </div>
      </div>

      <!-- 指标 -->
      <div class="grid grid-cols-2 gap-4 sm:flex sm:items-center sm:gap-6 flex-shrink-0">
        <div>
          <p class="text-[11px] text-neutral-400">同步频率</p>
          <p class="text-sm font-medium text-neutral-700 dark:text-neutral-200 mt-0.5">
            {{ frequencyLabel }}
          </p>
        </div>
        <div>
          <p class="text-[11px] text-neutral-400">今日数据量</p>
          <p class="text-sm font-medium text-neutral-700 dark:text-neutral-200 mt-0.5 tabular-nums">
            {{ todayRecords.toLocaleString() }} 条
          </p>
        </div>
      </div>

      <!-- 操作 -->
      <div class="flex flex-wrap gap-2 flex-shrink-0 pt-1 sm:pt-0">
        <AppButton
          v-if="!isCustomUpload && source.connectorAvailable"
          size="sm"
          variant="secondary"
          @click="emit('preview')"
        >
          试抓
        </AppButton>
        <AppButton
          v-if="isCustomUpload"
          size="sm"
          variant="primary"
          @click="emit('upload')"
        >
          上传数据
        </AppButton>
        <AppButton v-else size="sm" variant="secondary" @click="emit('configure')">
          配置
        </AppButton>
        <AppButton
          size="sm"
          :variant="source.enabled ? 'ghost' : 'primary'"
          @click="emit('toggle')"
        >
          {{ source.enabled ? '禁用' : '启用' }}
        </AppButton>
        <AppButton size="sm" variant="ghost" @click="emit('sync')">立即同步</AppButton>
      </div>
    </div>
  </AppCard>

  <!-- 可用：网格卡片 -->
  <AppCard v-else padding="md" hoverable class="flex flex-col h-full">
    <div class="flex items-start gap-3">
      <div
        :class="[
          'w-11 h-11 rounded-xl ring-1 ring-inset flex items-center justify-center flex-shrink-0',
          meta.brandColor,
        ]"
      >
        <component :is="meta.icon" class="w-5 h-5" />
      </div>
      <div class="flex-1 min-w-0">
        <div class="flex items-center gap-2 flex-wrap">
          <h3 class="text-[15px] font-semibold text-neutral-900 dark:text-neutral-100">
            {{ source.name }}
          </h3>
          <AppBadge v-if="!source.connectorAvailable" tone="neutral">待接入</AppBadge>
          <AppBadge v-else-if="meta.badge" :tone="badgeTone">{{ meta.badge }}</AppBadge>
        </div>
        <p class="text-xs text-neutral-500 dark:text-neutral-400 mt-1 leading-relaxed">
          {{ meta.description }}
        </p>
      </div>
    </div>

    <div
      class="mt-auto pt-4 border-t border-[color:var(--color-border)] flex flex-wrap gap-2"
    >
      <AppButton
        v-if="isCustomUpload"
        size="sm"
        variant="primary"
        @click="emit('upload')"
      >
        上传数据
      </AppButton>
      <template v-else>
        <AppButton
          v-if="source.connectorAvailable"
          size="sm"
          variant="secondary"
          @click="emit('preview')"
        >
          试抓
        </AppButton>
        <AppButton size="sm" variant="secondary" @click="emit('configure')">配置</AppButton>
        <AppButton
          size="sm"
          variant="primary"
          :disabled="!source.connectorAvailable"
          @click="emit('toggle')"
        >
          启用
        </AppButton>
      </template>
    </div>
  </AppCard>
</template>
