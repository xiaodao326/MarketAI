<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import {
  Dialog,
  DialogPanel,
  DialogTitle,
  TransitionChild,
  TransitionRoot,
} from '@headlessui/vue'
import {
  BeakerIcon,
  CheckCircleIcon,
  ClockIcon,
  ExclamationTriangleIcon,
  MagnifyingGlassIcon,
  XMarkIcon,
} from '@heroicons/vue/24/outline'
import AppButton from '@/components/ui/AppButton.vue'
import AppBadge from '@/components/ui/AppBadge.vue'
import { useDataSources } from '@/composables/useDataSources'
import type { CrawlPreviewPoint, CrawlPreviewResult, DataSource } from '@/types/datasource'

const props = defineProps<{
  source: DataSource | null
  open: boolean
  suggestedKeywords?: string[]
}>()

const emit = defineEmits<{
  close: []
}>()

const { previewCrawl } = useDataSources()

const keyword = ref('AI')
const days = ref(7)
const loading = ref(false)
const result = ref<CrawlPreviewResult | null>(null)
const showRawJson = ref(false)
/** 每次打开/切换数据源或发起新试抓递增，丢弃过期响应 */
let previewRunId = 0

const quickKeywords = computed(() => {
  const fromProject = (props.suggestedKeywords ?? []).filter((k) => k && k.trim().length > 0)
  return fromProject.length ? fromProject.slice(0, 8) : ['AI', 'SaaS', 'Notion', '智能客服']
})

watch(
  () => (props.open ? props.source?.code ?? null : null),
  () => {
    previewRunId++
    loading.value = false
    result.value = null
    showRawJson.value = false
    if (props.open) {
      keyword.value = quickKeywords.value[0] || 'AI'
      days.value = 7
    }
  },
  { immediate: true },
)

function parseRawData(raw: CrawlPreviewPoint['rawData']): Record<string, unknown> | null {
  if (!raw) return null
  if (typeof raw === 'object') return raw
  try {
    const parsed = JSON.parse(raw)
    return parsed && typeof parsed === 'object' ? (parsed as Record<string, unknown>) : null
  } catch {
    return { raw }
  }
}

const evidenceRawData = computed<Record<string, unknown> | null>(() => {
  const points = result.value?.points
  if (!points?.length) return null
  for (let i = points.length - 1; i >= 0; i--) {
    const parsed = parseRawData(points[i].rawData)
    if (parsed && Object.keys(parsed).length > 1) return parsed
  }
  return parseRawData(points[points.length - 1].rawData)
})

const maxValue = computed(() => {
  const points = result.value?.points
  if (!points?.length) return 1
  return Math.max(1, ...points.map((p) => Number(p.value) || 0))
})

async function runPreview(): Promise<void> {
  const source = props.source
  const kw = keyword.value.trim()
  if (!source || !kw || loading.value) return

  const runId = ++previewRunId
  const code = source.code
  loading.value = true
  result.value = null

  const isCurrent = () => runId === previewRunId && props.open && props.source?.code === code

  try {
    const res = await previewCrawl(code, kw, days.value)
    if (isCurrent()) result.value = res
  } catch (error: unknown) {
    if (isCurrent()) {
      result.value = {
        sourceCode: code,
        sourceName: source.name,
        keyword: kw,
        success: false,
        durationMs: 0,
        count: 0,
        points: [],
        errorMessage: error instanceof Error ? error.message : '请求失败',
      }
    }
  } finally {
    if (runId === previewRunId) loading.value = false
  }
}

function handleClose(): void {
  emit('close')
}
</script>

<template>
  <Teleport to="body">
    <TransitionRoot as="template" :show="open && !!source">
      <Dialog as="div" class="relative z-[1000]" @close="handleClose">
        <TransitionChild
          as="template"
          enter="duration-200 ease-out"
          enter-from="opacity-0"
          enter-to="opacity-100"
          leave="duration-150 ease-in"
          leave-from="opacity-100"
          leave-to="opacity-0"
        >
          <div class="fixed inset-0 bg-neutral-900/60 backdrop-blur-sm" />
        </TransitionChild>

        <div class="fixed inset-0 overflow-y-auto">
          <div class="flex min-h-full items-center justify-center p-4">
            <TransitionChild
              as="template"
              enter="duration-200 ease-out"
              enter-from="opacity-0 scale-95 translate-y-2"
              enter-to="opacity-100 scale-100 translate-y-0"
              leave="duration-150 ease-in"
              leave-from="opacity-100 scale-100 translate-y-0"
              leave-to="opacity-0 scale-95 translate-y-2"
            >
              <DialogPanel
                class="relative w-full max-w-2xl rounded-2xl bg-[color:var(--color-surface-elevated)] shadow-overlay border border-[color:var(--color-border)] overflow-hidden max-h-[90vh] flex flex-col"
              >
                <!-- Header -->
                <div
                  class="flex items-start justify-between px-6 py-5 border-b border-[color:var(--color-border)]"
                >
                  <div class="flex items-start gap-3">
                    <div
                      class="w-10 h-10 rounded-lg bg-brand-gradient flex items-center justify-center flex-shrink-0"
                    >
                      <BeakerIcon class="w-5 h-5 text-white" />
                    </div>
                    <div>
                      <DialogTitle
                        as="h3"
                        class="text-base font-semibold text-neutral-900 dark:text-neutral-100"
                      >
                        实时爬虫试抓 · {{ source?.name }}
                      </DialogTitle>
                      <p class="text-xs text-neutral-500 dark:text-neutral-400 mt-0.5">
                        即时执行真实抓取并核验原始采集证据（不写入项目数据库）
                      </p>
                    </div>
                  </div>
                  <button
                    type="button"
                    class="p-1 rounded text-neutral-400 hover:text-neutral-700 dark:hover:text-neutral-200 hover:bg-neutral-100 dark:hover:bg-neutral-800"
                    aria-label="关闭"
                    @click="handleClose"
                  >
                    <XMarkIcon class="w-5 h-5" />
                  </button>
                </div>

                <!-- Body -->
                <div class="flex-1 overflow-y-auto px-6 py-5 space-y-5">
                  <form class="flex flex-wrap items-center gap-2.5" @submit.prevent="runPreview">
                    <div class="relative flex-1 min-w-[200px]">
                      <MagnifyingGlassIcon
                        class="absolute left-3 top-1/2 -translate-y-1/2 w-4 h-4 text-neutral-400 pointer-events-none"
                      />
                      <input
                        v-model="keyword"
                        type="text"
                        placeholder="输入测试关键词，如 AI / SaaS / Notion"
                        class="w-full pl-9 pr-3.5 py-2 rounded-md border border-[color:var(--color-border)] bg-[color:var(--color-surface)] text-sm text-neutral-900 dark:text-neutral-100 focus:outline-none focus:border-brand-500 focus:ring-2 focus:ring-brand-500/15"
                      >
                    </div>
                    <select
                      v-model.number="days"
                      class="w-28 px-3 py-2 rounded-md border border-[color:var(--color-border)] bg-[color:var(--color-surface)] text-sm text-neutral-900 dark:text-neutral-100 focus:outline-none focus:border-brand-500 focus:ring-2 focus:ring-brand-500/15"
                    >
                      <option :value="1">
                        仅今日
                      </option>
                      <option :value="7">
                        近 7 天
                      </option>
                      <option :value="14">
                        近 14 天
                      </option>
                      <option :value="30">
                        近 30 天
                      </option>
                    </select>
                    <AppButton
                      type="submit"
                      variant="primary"
                      :loading="loading"
                      :disabled="!keyword.trim()"
                    >
                      {{ loading ? '抓取中…' : '开始抓取' }}
                    </AppButton>
                  </form>

                  <!-- 快捷关键词 -->
                  <div class="flex items-center flex-wrap gap-1.5">
                    <span class="text-[11px] text-neutral-400">快捷词:</span>
                    <button
                      v-for="kw in quickKeywords"
                      :key="kw"
                      type="button"
                      class="px-2.5 py-0.5 text-xs rounded-full border border-[color:var(--color-border)] text-neutral-600 dark:text-neutral-300 hover:border-brand-400 hover:text-brand-600 dark:hover:text-brand-400 transition-colors"
                      @click="keyword = kw"
                    >
                      {{ kw }}
                    </button>
                  </div>

                  <!-- 试抓结果 -->
                  <template v-if="result">
                    <div
                      :class="[
                        'flex items-center justify-between gap-3 px-4 py-3 rounded-xl border text-xs',
                        result.success
                          ? 'bg-emerald-50/70 dark:bg-emerald-500/10 border-emerald-200 dark:border-emerald-700/40 text-emerald-800 dark:text-emerald-200'
                          : 'bg-red-50/70 dark:bg-red-500/10 border-red-200 dark:border-red-700/40 text-red-700 dark:text-red-300',
                      ]"
                    >
                      <div class="flex items-center gap-2 min-w-0">
                        <CheckCircleIcon
                          v-if="result.success"
                          class="w-4 h-4 flex-shrink-0"
                        />
                        <ExclamationTriangleIcon
                          v-else
                          class="w-4 h-4 flex-shrink-0"
                        />
                        <span class="font-medium break-all">
                          {{
                            result.success
                              ? `抓取成功，共返回 ${result.count} 条趋势点`
                              : result.errorMessage || '抓取失败'
                          }}
                        </span>
                      </div>
                      <span class="inline-flex items-center gap-1 flex-shrink-0 tabular-nums opacity-80">
                        <ClockIcon class="w-3.5 h-3.5" />{{ result.durationMs }}ms
                      </span>
                    </div>

                    <div v-if="result.success && result.points.length" class="space-y-4">
                      <div class="rounded-xl border border-[color:var(--color-border)] overflow-hidden">
                        <table class="w-full text-xs">
                          <thead class="bg-[color:var(--color-surface-muted)] text-neutral-500 dark:text-neutral-400">
                            <tr>
                              <th class="text-left font-medium px-3.5 py-2.5">
                                日期
                              </th>
                              <th class="text-left font-medium px-3.5 py-2.5">
                                指标
                              </th>
                              <th class="text-right font-medium px-3.5 py-2.5">
                                数值
                              </th>
                              <th class="text-left font-medium px-3.5 py-2.5 w-32">
                                相对热度
                              </th>
                              <th class="text-right font-medium px-3.5 py-2.5">
                                可信度
                              </th>
                            </tr>
                          </thead>
                          <tbody class="divide-y divide-[color:var(--color-border)]">
                            <tr
                              v-for="(p, idx) in result.points"
                              :key="`${p.dataDate}-${p.metricType}-${idx}`"
                              class="hover:bg-[color:var(--color-surface-muted)]/60"
                            >
                              <td class="px-3.5 py-2 font-mono text-neutral-700 dark:text-neutral-200">
                                {{ p.dataDate }}
                              </td>
                              <td class="px-3.5 py-2">
                                <AppBadge tone="neutral">
                                  {{ p.metricType }}
                                </AppBadge>
                              </td>
                              <td
                                class="px-3.5 py-2 text-right font-semibold tabular-nums text-neutral-900 dark:text-neutral-100"
                              >
                                {{ Number(p.value).toLocaleString() }}
                              </td>
                              <td class="px-3.5 py-2">
                                <div class="h-1.5 w-full rounded-full bg-neutral-200/70 dark:bg-neutral-800 overflow-hidden">
                                  <div
                                    class="h-full rounded-full bg-brand-500 transition-all duration-300"
                                    :style="{ width: `${Math.max(4, (Number(p.value) / maxValue) * 100)}%` }"
                                  />
                                </div>
                              </td>
                              <td class="px-3.5 py-2 text-right tabular-nums text-neutral-500 dark:text-neutral-400">
                                {{ Math.round(Number(p.confidence ?? 1) * 100) }}%
                              </td>
                            </tr>
                          </tbody>
                        </table>
                      </div>

                      <!-- 原始抓取证据 -->
                      <div
                        v-if="evidenceRawData"
                        class="rounded-xl border border-[color:var(--color-border)] p-4 bg-[color:var(--color-surface-muted)]/50"
                      >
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
                        >{{ JSON.stringify(evidenceRawData, null, 2) }}</pre>
                      </div>
                    </div>

                    <div
                      v-else-if="result.success && !result.points.length"
                      class="py-6 text-center text-xs text-neutral-500 dark:text-neutral-400"
                    >
                      接口连通正常，但该关键词在所选日期范围内暂无匹配数据
                    </div>
                  </template>

                  <div
                    v-else-if="!loading"
                    class="py-10 text-center text-xs text-neutral-400"
                  >
                    输入任意关键词并点击「开始抓取」，立即验证该数据源连接器的实时返回与数据结构
                  </div>
                </div>
              </DialogPanel>
            </TransitionChild>
          </div>
        </div>
      </Dialog>
    </TransitionRoot>
  </Teleport>
</template>
