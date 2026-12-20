<script setup lang="ts">
import { ref, computed } from 'vue'
import type { CrawlPreviewResult, DataSourceItem } from '@/types/datasource'
import { datasourceApi } from '@/api/datasource'
import AppButton from '@/components/ui/AppButton.vue'
import AppBadge from '@/components/ui/AppBadge.vue'
import {
  XMarkIcon,
  BeakerIcon,
  MagnifyingGlassIcon,
  CheckCircleIcon,
  ExclamationTriangleIcon,
  ClockIcon,
} from '@heroicons/vue/24/outline'

const props = defineProps<{
  source: DataSourceItem
  suggestedKeywords?: string[]
}>()

const emit = defineEmits<{ (e: 'close'): void }>()

const keyword = ref(props.suggestedKeywords?.[0] || 'AI客服')
const days = ref(7)
const loading = ref(false)
const result = ref<CrawlPreviewResult | null>(null)
const showRawJson = ref(false)

const evidencePoint = computed(() => {
  if (!result.value?.points?.length) return null
  // 取最后一条含丰富 rawData 的记录用于展示抓取证据
  return [...result.value.points].reverse().find((p) => p.rawData && Object.keys(p.rawData).length > 1)
    || result.value.points[result.value.points.length - 1]
})

const maxValue = computed(() => {
  if (!result.value?.points?.length) return 1
  return Math.max(1, ...result.value.points.map((p) => Number(p.value) || 0))
})

async function runPreview() {
  if (!keyword.value.trim()) return
  loading.value = true
  result.value = null
  try {
    result.value = await datasourceApi.previewCrawl(props.source.code, keyword.value.trim(), days.value)
  } catch (e: unknown) {
    result.value = {
      sourceCode: props.source.code,
      sourceName: props.source.name,
      keyword: keyword.value.trim(),
      crawlMode: props.source.crawlMode,
      success: false,
      durationMs: 0,
      count: 0,
      points: [],
      errorMessage: e instanceof Error ? e.message : '请求失败',
    }
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <div class="fixed inset-0 z-50 flex items-center justify-center p-4 bg-black/50 backdrop-blur-xs animate-fade-in">
    <div class="w-full max-w-2xl rounded-2xl bg-[color:var(--color-surface-elevated)] border border-[color:var(--color-border)] shadow-overlay overflow-hidden animate-slide-up">
      <!-- 头部 -->
      <div class="flex items-center justify-between px-6 py-4 border-b border-[color:var(--color-border)]">
        <div class="flex items-center gap-2.5">
          <div class="w-8 h-8 rounded-lg bg-brand-50 dark:bg-brand-500/15 flex items-center justify-center text-brand-600 dark:text-brand-400">
            <BeakerIcon class="w-4 h-4" />
          </div>
          <div>
            <h3 class="text-base font-semibold text-neutral-900 dark:text-neutral-100">
              实时爬虫试抓 · {{ source.name }}
            </h3>
            <p class="text-xs text-neutral-500 dark:text-neutral-400">
              即时执行真实网络抓取并展示原始采集证据（不写入项目数据库）
            </p>
          </div>
        </div>
        <button
          type="button"
          class="p-1.5 rounded-md text-neutral-400 hover:text-neutral-600 dark:hover:text-neutral-200 hover:bg-neutral-100 dark:hover:bg-neutral-800 transition-colors"
          @click="emit('close')"
        >
          <XMarkIcon class="w-5 h-5" />
        </button>
      </div>

      <!-- 主内容 -->
      <div class="px-6 py-5 space-y-5 max-h-[75vh] overflow-y-auto">
        <!-- 输入控制行 -->
        <form class="flex flex-wrap items-center gap-2.5" @submit.prevent="runPreview">
          <div class="relative flex-1 min-w-[200px]">
            <MagnifyingGlassIcon class="absolute left-3 top-1/2 -translate-y-1/2 w-4 h-4 text-neutral-400 pointer-events-none" />
            <input
              v-model="keyword"
              type="text"
              placeholder="输入测试关键词，如 AI客服 / Notion / 跨境电商"
              class="ds-input pl-9 py-2"
            />
          </div>
          <select v-model.number="days" class="ds-input w-28 py-2">
            <option :value="1">仅今日</option>
            <option :value="7">近 7 天</option>
            <option :value="14">近 14 天</option>
            <option :value="30">近 30 天</option>
          </select>
          <AppButton type="submit" :loading="loading">
            {{ loading ? '抓取中…' : '开始抓取' }}
          </AppButton>
        </form>

        <!-- 快捷关键词 -->
        <div v-if="suggestedKeywords?.length" class="flex items-center flex-wrap gap-1.5">
          <span class="text-[11px] text-neutral-400">项目关键词:</span>
          <button
            v-for="kw in suggestedKeywords.slice(0, 8)"
            :key="kw"
            type="button"
            class="px-2 py-0.5 text-xs rounded-full border border-[color:var(--color-border)] text-neutral-600 dark:text-neutral-300 hover:border-brand-400 hover:text-brand-600 dark:hover:text-brand-400 transition-colors"
            @click="keyword = kw"
          >
            {{ kw }}
          </button>
        </div>

        <!-- 执行结果 -->
        <template v-if="result">
          <!-- 状态条 -->
          <div
            :class="[
              'flex items-center justify-between gap-3 px-4 py-3 rounded-xl border text-xs',
              result.success
                ? 'bg-emerald-50/70 dark:bg-emerald-500/10 border-emerald-200 dark:border-emerald-700/40 text-emerald-800 dark:text-emerald-200'
                : 'bg-red-50/70 dark:bg-red-500/10 border-red-200 dark:border-red-700/40 text-red-700 dark:text-red-300',
            ]"
          >
            <div class="flex items-center gap-2 min-w-0">
              <CheckCircleIcon v-if="result.success" class="w-4 h-4 flex-shrink-0" />
              <ExclamationTriangleIcon v-else class="w-4 h-4 flex-shrink-0" />
              <span class="font-medium truncate">
                {{ result.success ? `抓取成功，共返回 ${result.count} 条趋势点` : result.errorMessage || '抓取失败' }}
              </span>
            </div>
            <span class="inline-flex items-center gap-1 flex-shrink-0 tabular-nums opacity-80">
              <ClockIcon class="w-3.5 h-3.5" />{{ result.durationMs }}ms
            </span>
          </div>

          <!-- 时序数据柱状预览 + 明细表 -->
          <div v-if="result.success && result.points.length" class="space-y-4">
            <div class="rounded-xl border border-[color:var(--color-border)] overflow-hidden">
              <table class="w-full text-xs">
                <thead class="bg-[color:var(--color-surface-muted)] text-neutral-500 dark:text-neutral-400">
                  <tr>
                    <th class="text-left font-medium px-3.5 py-2.5">日期</th>
                    <th class="text-left font-medium px-3.5 py-2.5">指标</th>
                    <th class="text-right font-medium px-3.5 py-2.5">数值</th>
                    <th class="text-left font-medium px-3.5 py-2.5 w-36">相对热度</th>
                    <th class="text-right font-medium px-3.5 py-2.5">可信度</th>
                  </tr>
                </thead>
                <tbody class="divide-y divide-[color:var(--color-border)]">
                  <tr v-for="p in result.points" :key="p.dataDate" class="hover:bg-[color:var(--color-surface-muted)]/60">
                    <td class="px-3.5 py-2 font-mono text-neutral-700 dark:text-neutral-200">{{ p.dataDate }}</td>
                    <td class="px-3.5 py-2">
                      <AppBadge tone="neutral" size="sm">{{ p.metricType }}</AppBadge>
                    </td>
                    <td class="px-3.5 py-2 text-right font-semibold tabular-nums text-neutral-900 dark:text-neutral-100">
                      {{ Number(p.value).toLocaleString() }}
                    </td>
                    <td class="px-3.5 py-2">
                      <div class="h-1.5 w-full rounded-full bg-neutral-100 dark:bg-neutral-800 overflow-hidden">
                        <div
                          class="h-full rounded-full bg-brand-500 transition-all duration-300"
                          :style="{ width: `${Math.max(4, (Number(p.value) / maxValue) * 100)}%` }"
                        />
                      </div>
                    </td>
                    <td class="px-3.5 py-2 text-right tabular-nums text-neutral-500">
                      {{ Math.round(Number(p.confidence ?? 1) * 100) }}%
                    </td>
                  </tr>
                </tbody>
              </table>
            </div>

            <!-- 原始抓取证据 (rawData) -->
            <div v-if="evidencePoint?.rawData" class="rounded-xl border border-[color:var(--color-border)] p-4 bg-[color:var(--color-surface-muted)]/50">
              <div class="flex items-center justify-between mb-2">
                <span class="text-xs font-semibold text-neutral-700 dark:text-neutral-200">
                  抓取原始证据 (rawData)
                </span>
                <button
                  type="button"
                  class="text-xs text-brand-600 dark:text-brand-400 hover:underline"
                  @click="showRawJson = !showRawJson"
                >
                  {{ showRawJson ? '收起 JSON' : '展开完整 JSON' }}
                </button>
              </div>
              <pre
                :class="[
                  'text-[11px] font-mono text-neutral-600 dark:text-neutral-300 overflow-x-auto whitespace-pre-wrap break-all',
                  showRawJson ? 'max-h-72' : 'max-h-32 overflow-hidden',
                ]"
              >{{ JSON.stringify(evidencePoint.rawData, null, 2) }}</pre>
            </div>
          </div>
        </template>

        <div v-else-if="!loading" class="py-10 text-center text-xs text-neutral-400">
          输入任意市场关键词并点击「开始抓取」，立即验证该爬虫的实时响应与数据结构
        </div>
      </div>
    </div>
  </div>
</template>
