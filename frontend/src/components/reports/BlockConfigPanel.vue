<script setup lang="ts">
import { computed, onBeforeUnmount, reactive, watch } from 'vue'
import { XMarkIcon } from '@heroicons/vue/24/outline'
import type { CoverConfig, ReportBlock } from '@/types/report'
import { BLOCK_DEFINITIONS } from '@/utils/reportBlocks'

const props = defineProps<{
  open: boolean
  block: ReportBlock | null
  coverConfig?: CoverConfig
  /** 报告所属项目 ID，仅用于综合评分 block 的只读展示 */
  projectId?: number
}>()

const emit = defineEmits<{
  close: []
  update: [id: string, config: Record<string, unknown>]
  'update-cover': [patch: Partial<CoverConfig>]
}>()

/** 指标选项：与 block 注册表的示例数据保持一致 */
const METRIC_OPTIONS = [
  { value: 'search', label: '搜索指数' },
  { value: 'social', label: '社交热度' },
  { value: 'sentiment', label: '情感倾向' },
]

const TIME_RANGE_OPTIONS = [
  { value: '7d', label: '近 7 天' },
  { value: '30d', label: '近 30 天' },
  { value: '90d', label: '近 90 天' },
]

const CHART_TYPE_OPTIONS = [
  { value: 'line', label: '折线图' },
  { value: 'area', label: '面积图' },
]

interface ConfigForm {
  subtitle: string
  dataSourceId: string
  metrics: string[]
  timeRange: string
  chartType: string
  metric: string
  columnsText: string
  title: string
  maxItems: number
  content: string
  autoRefresh: boolean
}

/** 面板本地表单：输入即时 emit，父组件更新 props.block 后再回写校验 */
const form = reactive<ConfigForm>({
  subtitle: '',
  dataSourceId: '',
  metrics: [],
  timeRange: '30d',
  chartType: 'line',
  metric: 'social',
  columnsText: '',
  title: '',
  maxItems: 3,
  content: '',
  autoRefresh: false,
})

const inputClass =
  'w-full rounded-md border border-neutral-200 bg-white px-2.5 py-1.5 text-xs text-neutral-700 placeholder:text-neutral-400 focus:border-brand-400 focus:outline-none focus:ring-2 focus:ring-brand-500/15 dark:border-neutral-700 dark:bg-neutral-800 dark:text-neutral-200'
const labelClass = 'mb-1 block text-[11px] font-medium text-neutral-600 dark:text-neutral-300'
const hintClass = 'mt-1 text-[11px] leading-relaxed text-neutral-400'
const checkboxRowClass =
  'flex cursor-pointer items-center gap-2 rounded-md border border-neutral-200 px-2.5 py-1.5 text-neutral-600 transition-colors hover:border-brand-300 hover:bg-brand-50/50 dark:border-neutral-700 dark:text-neutral-300 dark:hover:border-brand-500 dark:hover:bg-neutral-800'
const infoClass =
  'rounded-md border border-dashed border-neutral-200 px-3 py-4 text-center text-xs leading-relaxed text-neutral-400 dark:border-neutral-700'

const blockLabel = computed(() =>
  props.block ? BLOCK_DEFINITIONS[props.block.type]?.label ?? props.block.type : '',
)

function readString(value: unknown, fallback = ''): string {
  return typeof value === 'string' ? value : fallback
}

function readStringArray(value: unknown): string[] {
  if (!Array.isArray(value)) return []
  return value.filter((item): item is string => typeof item === 'string')
}

function readNumber(value: unknown, fallback: number): number {
  return typeof value === 'number' && Number.isFinite(value) ? value : fallback
}

/** 逗号分隔的列名与数组互转，同时兼容中文逗号 */
function parseColumns(text: string): string[] {
  return text
    .split(/[,，]/)
    .map((item) => item.trim())
    .filter(Boolean)
}

/**
 * 从 block / coverConfig 同步本地表单。
 * 只在值确实不同时赋值，避免输入过程中把已 emit 的内容又覆盖回去造成光标跳动。
 */
function syncFromSource(): void {
  const config = props.block?.config ?? {}

  const subtitle = readString(props.coverConfig?.subtitle)
  if (form.subtitle !== subtitle) form.subtitle = subtitle

  const dataSourceId = readString(config.dataSourceId)
  if (form.dataSourceId !== dataSourceId) form.dataSourceId = dataSourceId

  const metrics = readStringArray(config.metrics)
  if (form.metrics.join(',') !== metrics.join(',')) form.metrics = metrics

  const timeRange = readString(config.timeRange, '30d')
  if (form.timeRange !== timeRange) form.timeRange = timeRange

  const chartType = readString(config.chartType, 'line')
  if (form.chartType !== chartType) form.chartType = chartType

  const metric = readString(config.metric, 'social')
  if (form.metric !== metric) form.metric = metric

  const columns = readStringArray(config.columns)
  if (parseColumns(form.columnsText).join(',') !== columns.join(',')) {
    form.columnsText = columns.join(', ')
  }

  const title = readString(config.title)
  if (form.title !== title) form.title = title

  const maxItems = readNumber(config.maxItems, 3)
  if (form.maxItems !== maxItems) form.maxItems = maxItems

  const content = readString(config.content)
  if (form.content !== content) form.content = content

  const autoRefresh = config.autoRefresh === true
  if (form.autoRefresh !== autoRefresh) form.autoRefresh = autoRefresh
}

watch(() => [props.open, props.block, props.coverConfig] as const, syncFromSource, {
  deep: true,
  immediate: true,
})

/** 合并后的完整 config 交给页面统一写回 block */
function emitConfig(patch: Record<string, unknown>): void {
  if (!props.block) return
  emit('update', props.block.id, { ...props.block.config, ...patch })
}

function onSubtitleInput(event: Event): void {
  const value = (event.target as HTMLInputElement).value
  form.subtitle = value
  emit('update-cover', { subtitle: value })
}

function onDataSourceInput(event: Event): void {
  const value = (event.target as HTMLInputElement).value
  form.dataSourceId = value
  emitConfig({ dataSourceId: value })
}

function onMetricsChange(metric: string, event: Event): void {
  const checked = (event.target as HTMLInputElement).checked
  const next = checked
    ? [...form.metrics, metric]
    : form.metrics.filter((item) => item !== metric)
  form.metrics = next
  emitConfig({ metrics: next })
}

function onTimeRangeChange(event: Event): void {
  const value = (event.target as HTMLSelectElement).value
  form.timeRange = value
  emitConfig({ timeRange: value })
}

function onChartTypeChange(event: Event): void {
  const value = (event.target as HTMLSelectElement).value
  form.chartType = value
  emitConfig({ chartType: value })
}

function onMetricChange(event: Event): void {
  const value = (event.target as HTMLSelectElement).value
  form.metric = value
  emitConfig({ metric: value })
}

function onColumnsInput(event: Event): void {
  const value = (event.target as HTMLInputElement).value
  form.columnsText = value
  emitConfig({ columns: parseColumns(value) })
}

function onTitleInput(event: Event): void {
  const value = (event.target as HTMLInputElement).value
  form.title = value
  emitConfig({ title: value })
}

function onMaxItemsChange(event: Event): void {
  const parsed = Number((event.target as HTMLInputElement).value)
  const next = Number.isFinite(parsed) ? Math.min(20, Math.max(1, Math.round(parsed))) : 3
  form.maxItems = next
  emitConfig({ maxItems: next })
}

function onContentInput(event: Event): void {
  const value = (event.target as HTMLTextAreaElement).value
  form.content = value
  emitConfig({ content: value })
}

function onAutoRefreshChange(event: Event): void {
  const checked = (event.target as HTMLInputElement).checked
  form.autoRefresh = checked
  emitConfig({ autoRefresh: checked })
}

function handleKeydown(event: KeyboardEvent): void {
  if (event.key !== 'Escape') return
  event.preventDefault()
  emit('close')
}

// 面板打开时监听 Esc，关闭或卸载时移除
watch(
  () => props.open,
  (open) => {
    if (open) document.addEventListener('keydown', handleKeydown)
    else document.removeEventListener('keydown', handleKeydown)
  },
  { immediate: true },
)

onBeforeUnmount(() => {
  document.removeEventListener('keydown', handleKeydown)
})
</script>

<template>
  <Teleport to="body">
    <Transition name="config-fade">
      <div
        v-if="open"
        class="fixed bottom-0 left-0 right-0 top-16 z-30 bg-neutral-900/20"
        @click="emit('close')"
      />
    </Transition>

    <Transition name="config-slide">
      <aside
        v-if="open && block"
        class="fixed bottom-0 right-0 top-16 z-40 flex w-[320px] flex-col border-l border-neutral-200 bg-surface shadow-2xl dark:border-neutral-800"
        role="dialog"
        aria-modal="true"
        :aria-label="`${blockLabel}配置`"
      >
        <header
          class="flex items-center justify-between border-b border-neutral-200 px-4 py-3 dark:border-neutral-800"
        >
          <div>
            <p class="text-sm font-semibold text-neutral-900 dark:text-neutral-100">
              {{ blockLabel }}
            </p>
            <p class="text-[11px] text-neutral-400">
              组件配置
            </p>
          </div>
          <button
            type="button"
            class="inline-flex h-7 w-7 items-center justify-center rounded text-neutral-400 hover:bg-neutral-100 hover:text-neutral-700 dark:hover:bg-neutral-800 dark:hover:text-neutral-200"
            aria-label="关闭配置面板"
            @click="emit('close')"
          >
            <XMarkIcon class="h-4 w-4" />
          </button>
        </header>

        <div class="flex-1 space-y-5 overflow-y-auto px-4 py-4 text-xs">
          <!-- 封面：副标题写入报告级 coverConfig -->
          <div v-if="block?.type === 'cover'">
            <label
              :class="labelClass"
              for="config-cover-subtitle"
            >封面副标题</label>
            <input
              id="config-cover-subtitle"
              type="text"
              :value="form.subtitle"
              maxlength="120"
              placeholder="例如：2026 年 Q1 市场洞察"
              :class="inputClass"
              @input="onSubtitleInput"
            >
            <p :class="hintClass">
              副标题写在报告级封面配置中，对整份报告生效。
            </p>
          </div>

          <!-- 综合评分：项目只读展示，数据源可选 -->
          <div
            v-else-if="block?.type === 'score'"
            class="space-y-4"
          >
            <div>
              <p :class="labelClass">
                项目 ID
              </p>
              <p
                class="rounded-md bg-neutral-100 px-2.5 py-1.5 tabular-nums text-neutral-600 dark:bg-neutral-800 dark:text-neutral-300"
              >
                {{ projectId ?? '—' }}
              </p>
              <p :class="hintClass">
                只读，来自当前报告所属项目。
              </p>
            </div>
            <div>
              <label
                :class="labelClass"
                for="config-data-source"
              >数据源 ID（可选）</label>
              <input
                id="config-data-source"
                type="text"
                :value="form.dataSourceId"
                placeholder="留空使用项目默认数据源"
                :class="inputClass"
                @input="onDataSourceInput"
              >
            </div>
          </div>

          <!-- 趋势图：指标多选、时间范围、图表类型 -->
          <template v-else-if="block?.type === 'trend_chart'">
            <div>
              <p :class="labelClass">
                指标（可多选）
              </p>
              <div class="space-y-1.5">
                <label
                  v-for="option in METRIC_OPTIONS"
                  :key="option.value"
                  :class="checkboxRowClass"
                >
                  <input
                    type="checkbox"
                    class="h-3.5 w-3.5 accent-brand-500"
                    :checked="form.metrics.includes(option.value)"
                    @change="onMetricsChange(option.value, $event)"
                  >
                  <span>{{ option.label }}</span>
                </label>
              </div>
            </div>
            <div>
              <label
                :class="labelClass"
                for="config-trend-range"
              >时间范围</label>
              <select
                id="config-trend-range"
                :value="form.timeRange"
                :class="inputClass"
                @change="onTimeRangeChange"
              >
                <option
                  v-for="option in TIME_RANGE_OPTIONS"
                  :key="option.value"
                  :value="option.value"
                >
                  {{ option.label }}
                </option>
              </select>
            </div>
            <div>
              <label
                :class="labelClass"
                for="config-trend-type"
              >图表类型</label>
              <select
                id="config-trend-type"
                :value="form.chartType"
                :class="inputClass"
                @change="onChartTypeChange"
              >
                <option
                  v-for="option in CHART_TYPE_OPTIONS"
                  :key="option.value"
                  :value="option.value"
                >
                  {{ option.label }}
                </option>
              </select>
            </div>
          </template>

          <!-- 柱状图：指标多选、时间范围 -->
          <template v-else-if="block?.type === 'bar_chart'">
            <div>
              <p :class="labelClass">
                指标（可多选）
              </p>
              <div class="space-y-1.5">
                <label
                  v-for="option in METRIC_OPTIONS"
                  :key="option.value"
                  :class="checkboxRowClass"
                >
                  <input
                    type="checkbox"
                    class="h-3.5 w-3.5 accent-brand-500"
                    :checked="form.metrics.includes(option.value)"
                    @change="onMetricsChange(option.value, $event)"
                  >
                  <span>{{ option.label }}</span>
                </label>
              </div>
            </div>
            <div>
              <label
                :class="labelClass"
                for="config-bar-range"
              >时间范围</label>
              <select
                id="config-bar-range"
                :value="form.timeRange"
                :class="inputClass"
                @change="onTimeRangeChange"
              >
                <option
                  v-for="option in TIME_RANGE_OPTIONS"
                  :key="option.value"
                  :value="option.value"
                >
                  {{ option.label }}
                </option>
              </select>
            </div>
          </template>

          <!-- 饼图：指标单选、时间范围 -->
          <template v-else-if="block?.type === 'pie_chart'">
            <div>
              <label
                :class="labelClass"
                for="config-pie-metric"
              >指标</label>
              <select
                id="config-pie-metric"
                :value="form.metric"
                :class="inputClass"
                @change="onMetricChange"
              >
                <option
                  v-for="option in METRIC_OPTIONS"
                  :key="option.value"
                  :value="option.value"
                >
                  {{ option.label }}
                </option>
              </select>
            </div>
            <div>
              <label
                :class="labelClass"
                for="config-pie-range"
              >时间范围</label>
              <select
                id="config-pie-range"
                :value="form.timeRange"
                :class="inputClass"
                @change="onTimeRangeChange"
              >
                <option
                  v-for="option in TIME_RANGE_OPTIONS"
                  :key="option.value"
                  :value="option.value"
                >
                  {{ option.label }}
                </option>
              </select>
            </div>
          </template>

          <!-- 雷达图：指标多选 -->
          <div v-else-if="block?.type === 'radar'">
            <p :class="labelClass">
              指标（可多选）
            </p>
            <div class="space-y-1.5">
              <label
                v-for="option in METRIC_OPTIONS"
                :key="option.value"
                :class="checkboxRowClass"
              >
                <input
                  type="checkbox"
                  class="h-3.5 w-3.5 accent-brand-500"
                  :checked="form.metrics.includes(option.value)"
                  @change="onMetricsChange(option.value, $event)"
                >
                <span>{{ option.label }}</span>
              </label>
            </div>
          </div>

          <!-- 数据表格：逗号分隔的列名 -->
          <div v-else-if="block?.type === 'table'">
            <label
              :class="labelClass"
              for="config-table-columns"
            >列名</label>
            <input
              id="config-table-columns"
              type="text"
              :value="form.columnsText"
              placeholder="指标, 数值, 变化"
              :class="inputClass"
              @input="onColumnsInput"
            >
            <p :class="hintClass">
              使用逗号分隔，输入后即时更新表头。
            </p>
          </div>

          <!-- 用户画像：可选标题 -->
          <div v-else-if="block?.type === 'persona'">
            <label
              :class="labelClass"
              for="config-persona-title"
            >标题（可选）</label>
            <input
              id="config-persona-title"
              type="text"
              :value="form.title"
              placeholder="默认使用「用户画像」"
              :class="inputClass"
              @input="onTitleInput"
            >
          </div>

          <!-- 用户痛点：可选标题与最大条数 -->
          <template v-else-if="block?.type === 'pain_points'">
            <div>
              <label
                :class="labelClass"
                for="config-pain-title"
              >标题（可选）</label>
              <input
                id="config-pain-title"
                type="text"
                :value="form.title"
                placeholder="默认使用「用户痛点」"
                :class="inputClass"
                @input="onTitleInput"
              >
            </div>
            <div>
              <label
                :class="labelClass"
                for="config-pain-max"
              >最大条数</label>
              <input
                id="config-pain-max"
                type="number"
                min="1"
                max="20"
                :value="form.maxItems"
                :class="inputClass"
                @change="onMaxItemsChange"
              >
            </div>
          </template>

          <!-- 机会矩阵：可选标题 -->
          <div v-else-if="block?.type === 'opportunity_grid'">
            <label
              :class="labelClass"
              for="config-opportunity-title"
            >标题（可选）</label>
            <input
              id="config-opportunity-title"
              type="text"
              :value="form.title"
              placeholder="默认使用「机会矩阵」"
              :class="inputClass"
              @input="onTitleInput"
            >
          </div>

          <!-- AI 洞察：内容与自动刷新开关 -->
          <template v-else-if="block?.type === 'ai_insight'">
            <div>
              <label
                :class="labelClass"
                for="config-insight-content"
              >洞察内容</label>
              <textarea
                id="config-insight-content"
                :value="form.content"
                rows="6"
                placeholder="输入希望展示的市场洞察…"
                :class="inputClass"
                @input="onContentInput"
              />
            </div>
            <label :class="checkboxRowClass">
              <input
                type="checkbox"
                class="h-3.5 w-3.5 accent-brand-500"
                :checked="form.autoRefresh"
                @change="onAutoRefreshChange"
              >
              <span>自动刷新（本阶段仅作标记）</span>
            </label>
          </template>

          <!-- 富文本与分页：无表单，只展示说明 -->
          <p
            v-else-if="block?.type === 'rich_text'"
            :class="infoClass"
          >
            富文本内容请直接在画布中编辑。
          </p>
          <p
            v-else-if="block?.type === 'page_break'"
            :class="infoClass"
          >
            分页标记无配置项。
          </p>
        </div>

        <footer class="border-t border-neutral-200 p-3 dark:border-neutral-800">
          <button
            type="button"
            class="w-full rounded-md bg-brand-500 px-3 py-2 text-xs font-medium text-white transition-colors hover:bg-brand-600"
            @click="emit('close')"
          >
            完成
          </button>
        </footer>
      </aside>
    </Transition>
  </Teleport>
</template>

<style scoped>
.config-slide-enter-active,
.config-slide-leave-active {
  transition: transform 0.25s cubic-bezier(0.22, 1, 0.36, 1);
}

.config-slide-enter-from,
.config-slide-leave-to {
  transform: translateX(100%);
}

.config-fade-enter-active,
.config-fade-leave-active {
  transition: opacity 0.2s ease;
}

.config-fade-enter-from,
.config-fade-leave-to {
  opacity: 0;
}
</style>
