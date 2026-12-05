<script setup lang="ts">
import { ref, watch, onMounted, onUnmounted } from 'vue'
import * as echarts from 'echarts'
import type { EChartsCoreOption } from 'echarts'

type ChartType = 'line' | 'bar' | 'pie' | 'radar'

const props = defineProps<{
  type: ChartType
  config: Record<string, unknown>
  data: Record<string, unknown>
  /** 折线图是否使用面积填充 */
  area?: boolean
}>()

const chartEl = ref<HTMLDivElement>()
let chart: echarts.ECharts | null = null

// 与 dashboard 图表一致的品牌色板
const PALETTE = [
  '#315F92', // brand-500
  '#2563EB', // blue-600
  '#D97706', // amber-600
  '#059669', // emerald-600
  '#B91C1C', // red-700
  '#78716C', // stone-500
  '#5F86AD', // accent-500
  '#CA8A04', // yellow-600
]

interface LineBarSeries {
  name: string
  data: number[]
}

interface LineBarData {
  categories: string[]
  series: LineBarSeries[]
}

interface PieItem {
  name: string
  value: number
}

interface RadarIndicator {
  name: string
  max: number
}

interface RadarSeriesItem {
  name: string
  values: number[]
}

interface RadarData {
  indicators: RadarIndicator[]
  series: RadarSeriesItem[]
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

function asRecords(value: unknown): Record<string, unknown>[] {
  return Array.isArray(value) ? value.filter(isRecord) : []
}

function asNumberArray(value: unknown): number[] {
  return Array.isArray(value)
    ? value.map((v) => (typeof v === 'number' && Number.isFinite(v) ? v : 0))
    : []
}

/** line/bar：缺失或类型不符时返回空数据，由 ECharts 渲染空图 */
function parseLineBar(data: Record<string, unknown>): LineBarData {
  const categories = Array.isArray(data.categories)
    ? data.categories.filter((v): v is string => typeof v === 'string')
    : []
  const series = asRecords(data.series)
    .map((s) => ({
      name: typeof s.name === 'string' ? s.name : '',
      data: asNumberArray(s.data),
    }))
    .filter((s) => s.name !== '' || s.data.length > 0)
  if (categories.length === 0 || series.length === 0) {
    return { categories: [], series: [] }
  }
  return { categories, series }
}

/** pie：data.series 为扁平的 { name, value } 数组 */
function parsePie(data: Record<string, unknown>): PieItem[] {
  return asRecords(data.series)
    .map((item) => ({
      name: typeof item.name === 'string' ? item.name : '',
      value: typeof item.value === 'number' && Number.isFinite(item.value) ? item.value : 0,
    }))
    .filter((item) => item.name !== '')
}

/** radar：indicators 定义维度上限，series 提供各维度值 */
function parseRadar(data: Record<string, unknown>): RadarData {
  const indicators = asRecords(data.indicators)
    .map((i) => ({
      name: typeof i.name === 'string' ? i.name : '',
      max: typeof i.max === 'number' && i.max > 0 ? i.max : 100,
    }))
    .filter((i) => i.name !== '')
  const series = asRecords(data.series)
    .map((s) => {
      const values = asNumberArray(s.values)
      return {
        name: typeof s.name === 'string' ? s.name : '',
        // 与 indicator 数量对齐，缺失维度补 0
        values: indicators.map((_, idx) => values[idx] ?? 0),
      }
    })
    .filter((s) => s.name !== '')
  if (indicators.length === 0 || series.length === 0) {
    return { indicators: [], series: [] }
  }
  return { indicators, series }
}

/** 时间范围枚举值映射为中文展示，未知值原样回退 */
const TIME_RANGE_LABELS: Record<string, string> = {
  '7d': '近 7 天',
  '30d': '近 30 天',
  '90d': '近 90 天',
}

function formatTimeRange(value: string): string {
  return TIME_RANGE_LABELS[value] ?? value
}

function isDark() {
  return document.documentElement.classList.contains('dark')
}

function buildOption(): EChartsCoreOption {
  const dark = isDark()
  const axisColor = dark ? '#A8A19B' : '#78716C'
  const splitColor = dark ? '#3A3330' : '#F4F1EF'
  const borderColor = dark ? '#3A3330' : '#E7E5E4'
  const bgColor = dark ? 'rgba(26, 26, 30, 0.95)' : 'rgba(255,255,255,0.96)'
  const textColor = dark ? '#F5F2F0' : '#292524'
  const timeRange =
    typeof props.config.timeRange === 'string' && props.config.timeRange !== ''
      ? formatTimeRange(props.config.timeRange)
      : ''

  const tooltip = {
    backgroundColor: bgColor,
    borderColor: borderColor,
    textStyle: { color: textColor, fontSize: 12 },
    padding: [8, 12],
    extraCssText: 'border-radius: 8px; box-shadow: 0 4px 16px rgba(0,0,0,0.08);',
  }

  // timeRange 仅作为副标题提示，不参与数据计算
  const title = timeRange
    ? {
        subtext: timeRange,
        left: 0,
        top: 0,
        subtextStyle: { color: axisColor, fontSize: 11 },
      }
    : undefined

  if (props.type === 'pie') {
    const items = parsePie(props.data)
    return {
      backgroundColor: 'transparent',
      title,
      tooltip: { ...tooltip, trigger: 'item' },
      legend: {
        show: items.length > 0,
        bottom: 0,
        textStyle: { color: axisColor, fontSize: 11 },
        itemWidth: 12,
        itemHeight: 8,
      },
      series: [
        {
          type: 'pie',
          radius: ['40%', '68%'],
          center: ['50%', '48%'],
          avoidLabelOverlap: true,
          itemStyle: { borderColor: dark ? '#201C1A' : '#FFFFFF', borderWidth: 2 },
          label: { color: axisColor, fontSize: 11 },
          labelLine: { lineStyle: { color: borderColor } },
          data: items,
        },
      ],
    }
  }

  if (props.type === 'radar') {
    const { indicators, series } = parseRadar(props.data)
    return {
      backgroundColor: 'transparent',
      title,
      tooltip: { ...tooltip, trigger: 'item' },
      legend: {
        show: series.length > 0,
        bottom: 0,
        textStyle: { color: axisColor, fontSize: 11 },
        itemWidth: 12,
        itemHeight: 8,
      },
      radar: {
        indicator: indicators,
        radius: '62%',
        center: ['50%', '48%'],
        axisName: { color: axisColor, fontSize: 11 },
        axisLine: { lineStyle: { color: borderColor } },
        splitLine: { lineStyle: { color: splitColor } },
        splitArea: { show: false },
      },
      series: [
        {
          type: 'radar',
          data: series.map((s) => ({ name: s.name, value: s.values })),
        },
      ],
      color: PALETTE,
    }
  }

  // line / bar
  const { categories, series } = parseLineBar(props.data)
  const isBar = props.type === 'bar'
  return {
    backgroundColor: 'transparent',
    title,
    grid: { top: timeRange ? 42 : 30, right: 30, bottom: 30, left: 50 },
    tooltip: {
      ...tooltip,
      trigger: 'axis',
      axisPointer: { type: isBar ? 'shadow' : 'cross', crossStyle: { color: borderColor } },
    },
    legend: {
      show: series.length > 1,
      top: timeRange ? 20 : 0,
      right: 0,
      textStyle: { color: axisColor, fontSize: 11 },
      itemWidth: 12,
      itemHeight: 8,
    },
    xAxis: {
      type: 'category',
      data: categories,
      boundaryGap: isBar,
      axisLine: { lineStyle: { color: borderColor } },
      axisTick: { show: false },
      axisLabel: { color: axisColor, fontSize: 11 },
    },
    yAxis: {
      type: 'value',
      axisLabel: { color: axisColor, fontSize: 11 },
      splitLine: { lineStyle: { color: splitColor, type: 'dashed' } },
      axisLine: { show: false },
      axisTick: { show: false },
    },
    series: series.map((s, idx) => {
      const color = PALETTE[idx % PALETTE.length]
      if (isBar) {
        return {
          name: s.name,
          type: 'bar',
          data: s.data,
          barMaxWidth: 32,
          itemStyle: { color, borderRadius: [4, 4, 0, 0] },
        }
      }
      const line = {
        name: s.name,
        type: 'line',
        smooth: true,
        data: s.data,
        symbol: 'circle',
        symbolSize: 5,
        showSymbol: false,
        emphasis: { showSymbol: true, scale: 1.5 },
        itemStyle: { color },
        lineStyle: { color, width: 2.5 },
      }
      // 仅面积图补充渐变填充，折线图保持纯线条
      if (!props.area) return line
      return {
        ...line,
        areaStyle: {
          color: new echarts.graphic.LinearGradient(0, 0, 0, 1, [
            { offset: 0, color: color + '28' },
            { offset: 1, color: color + '00' },
          ]),
        },
      }
    }),
  }
}

function resize() {
  chart?.resize()
}

function rerender() {
  chart?.setOption(buildOption(), true)
}

watch(() => props.type, rerender)
watch(() => props.config, rerender, { deep: true })
watch(() => props.data, rerender, { deep: true })

let themeObserver: MutationObserver | null = null

onMounted(() => {
  if (chartEl.value) {
    chart = echarts.init(chartEl.value)
    chart.setOption(buildOption())
  }
  window.addEventListener('resize', resize)
  // 监听 dark class 变化以同步主题
  themeObserver = new MutationObserver(rerender)
  themeObserver.observe(document.documentElement, { attributes: true, attributeFilter: ['class'] })
})

onUnmounted(() => {
  window.removeEventListener('resize', resize)
  themeObserver?.disconnect()
  chart?.dispose()
  chart = null
})
</script>

<template>
  <div ref="chartEl" class="w-full" style="height: 280px" />
</template>
