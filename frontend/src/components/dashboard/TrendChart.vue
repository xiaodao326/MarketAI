<script setup lang="ts">
import { ref, watch, onMounted, onUnmounted } from 'vue'
import * as echarts from 'echarts'
import type { EChartsCoreOption } from 'echarts'
import type { TrendData } from '@/types/dashboard'

const props = defineProps<{
  trendData: TrendData
  timeRange: string
}>()

const chartEl = ref<HTMLDivElement>()
let chart: echarts.ECharts | null = null

// Cloudflare Analytics 标志色：标志橙 + 工程蓝 + 翡翠绿
const COLORS: Record<string, string> = {
  '搜索热度': '#F6821F', // Cloudflare Orange
  '社媒讨论': '#0051C3', // Cloudflare Cobalt Blue
  '情感值':   '#10B981', // Emerald
  '情感值（代理）': '#10B981',
}

function seriesColor(name: string): string {
  return COLORS[name] ?? '#64748B'
}

function isSentimentSeries(name: string): boolean {
  return name.startsWith('情感值')
}

function isDark() {
  return document.documentElement.classList.contains('dark')
}

function buildOption(): EChartsCoreOption {
  const showZoom = props.timeRange !== '7d'
  const dark = isDark()
  const axisColor = dark ? '#84848E' : '#71717A'
  const splitColor = dark ? '#262629' : '#ECECEF'
  const borderColor = dark ? '#262629' : '#E4E4E7'
  const bgColor = dark ? 'rgba(20, 20, 20, 0.96)' : 'rgba(255, 255, 255, 0.98)'
  const textColor = dark ? '#F5F5F5' : '#111111'

  return {
    backgroundColor: 'transparent',
    grid: { top: 30, right: 48, bottom: showZoom ? 62 : 30, left: 54 },
    xAxis: {
      type: 'category',
      data: props.trendData.dates,
      boundaryGap: false,
      axisLine: { lineStyle: { color: borderColor } },
      axisTick: { show: false },
      axisLabel: { color: axisColor, fontSize: 11 },
    },
    yAxis: [
      {
        type: 'value',
        axisLabel: { color: axisColor, fontSize: 11 },
        splitLine: { lineStyle: { color: splitColor, type: 'dashed' } },
        axisLine: { show: false },
        axisTick: { show: false },
      },
      {
        type: 'value',
        min: 0,
        max: 100,
        axisLabel: { color: axisColor, fontSize: 11, formatter: '{value}%' },
        splitLine: { show: false },
        axisLine: { show: false },
        axisTick: { show: false },
      },
    ],
    tooltip: {
      trigger: 'axis',
      axisPointer: { type: 'cross', crossStyle: { color: borderColor } },
      backgroundColor: bgColor,
      borderColor: borderColor,
      textStyle: { color: textColor, fontSize: 12 },
      padding: [8, 12],
      extraCssText: 'border-radius: 8px; box-shadow: 0 4px 16px rgba(0,0,0,0.08);',
    },
    dataZoom: showZoom
      ? [
          { type: 'inside', start: 0, end: 100 },
          {
            type: 'slider',
            start: 0,
            end: 100,
            bottom: 5,
            height: 18,
            borderColor: borderColor,
            backgroundColor: 'transparent',
            fillerColor: 'rgba(49, 95, 146,0.10)',
            handleStyle: { color: '#315F92' },
            moveHandleStyle: { color: '#315F92' },
            textStyle: { color: axisColor, fontSize: 10 },
          },
        ]
      : [],
    series: props.trendData.series.map((s) => ({
      name: s.name,
      type: 'line',
      smooth: true,
      yAxisIndex: s.yaxisIndex,
      data: s.data,
      symbol: 'circle',
      symbolSize: 5,
      showSymbol: false,
      emphasis: { showSymbol: true, scale: 1.5 },
      itemStyle: { color: seriesColor(s.name) },
      lineStyle: {
        color: seriesColor(s.name),
        type: isSentimentSeries(s.name) ? 'dashed' : 'solid',
        width: 2.5,
      },
      areaStyle: {
        color: new echarts.graphic.LinearGradient(0, 0, 0, 1, [
          { offset: 0, color: seriesColor(s.name) + '28' },
          { offset: 1, color: seriesColor(s.name) + '00' },
        ]),
      },
    })),
  }
}

function resize() { chart?.resize() }
function rerender() { chart?.setOption(buildOption(), true) }

watch(() => props.trendData, rerender, { deep: true })
watch(() => props.timeRange, rerender)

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
  <div class="rounded-xl bg-[color:var(--color-surface)] border border-[color:var(--color-border)] shadow-card p-5">
    <!-- 图例 -->
    <div class="flex items-center justify-between mb-3 flex-wrap gap-3">
      <h3 class="text-sm font-semibold text-neutral-700 dark:text-neutral-200">趋势走势</h3>
      <div class="flex items-center gap-4">
        <div v-for="s in trendData.series" :key="s.name" class="flex items-center gap-1.5">
          <svg width="20" height="10" class="flex-shrink-0">
            <line
              x1="0" y1="5" x2="20" y2="5"
              :stroke="seriesColor(s.name)"
              stroke-width="2"
              :stroke-dasharray="isSentimentSeries(s.name) ? '3 2' : 'none'"
            />
            <circle cx="10" cy="5" r="2.5" :fill="seriesColor(s.name)" />
          </svg>
          <span class="text-xs text-neutral-600 dark:text-neutral-300">{{ s.name }}</span>
        </div>
      </div>
    </div>
    <div ref="chartEl" style="height: 300px; width: 100%;" />
  </div>
</template>
